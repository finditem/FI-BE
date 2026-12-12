package com.fmi.domain.notification.service;

import com.fmi.domain.notification.converter.NotificationConverter;
import com.fmi.domain.notification.data.Notification;
import com.fmi.domain.notification.data.NotificationSettings;
import com.fmi.domain.notification.data.enums.NotificationType;
import com.fmi.domain.notification.data.enums.ReferenceType;
import com.fmi.domain.notification.repository.NotificationRepository;
import com.fmi.domain.notification.repository.NotificationSettingsRepository;
import com.fmi.domain.user.user.data.User;
import java.time.Clock;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NotificationDeliveryService {

    private final NotificationRepository notificationRepository;

    private final NotificationSettingsRepository notificationSettingsRepository;

    private final NotificationConverter notificationConverter;

    private final SseEmitterService sseEmitterService;

    private final WebPushService webPushService;

    private final Clock clock;

    /**
     * 알림 생성 (내부 사용 - 다른 Service에서 호출)
     */
    @Transactional
    public void createNotification(
            User user,
            NotificationType type,
            String title,
            String message,
            ReferenceType referenceType,
            Long referenceId) {
        createNotification(user, type, title, message, referenceType, referenceId, null);
    }

    @Transactional
    public void createNotification(
            User user,
            NotificationType type,
            String title,
            String message,
            ReferenceType referenceType,
            Long referenceId,
            Long roomId) {
        // 알림 설정 확인
        NotificationSettings settings =
                notificationSettingsRepository.findByUser(user).orElse(null);

        // 설정이 없거나 해당 타입 알림이 켜져있으면 생성
        if (settings == null || isNotificationEnabled(settings, type)) {
            Notification notification = Notification.builder()
                    .user(user)
                    .type(type)
                    .title(title)
                    .message(message)
                    .referenceType(referenceType)
                    .referenceId(referenceId)
                    .roomId(roomId)
                    .build();

            notificationRepository.save(notification);

            log.info(" 알림 저장 완료: {}", notification.getNotificationId());

            // 트랜잭션 커밋 이후 SSE 전송 (실패 시에도 DB 저장은 보장)
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        try {
                            // SSE로 실시간 푸시
                            sseEmitterService.sendToUser(user.getId(), notificationConverter.toListDTO(notification));
                            log.info(
                                    "SSE 알림 전송 시도: userId={}, notificationId={}",
                                    user.getId(),
                                    notification.getNotificationId());
                        } catch (Exception e) {
                            log.warn("SSE 알림 전송 실패 (SSE 미연결 가능성): userId={}", user.getId(), e);
                        }
                        // Web Push 발송
                        try {
                            String url = buildNotificationUrl(referenceType, referenceId);
                            webPushService.sendPush(user, title, message, url, type.name());
                        } catch (Exception e) {
                            log.warn("Web Push 발송 실패: userId={}", user.getId(), e);
                        }
                    }
                });
            }
        }
    }

    /**
     * 알림 딥링크 URL 생성
     */
    private String buildNotificationUrl(ReferenceType referenceType, Long referenceId) {
        if (referenceType == null || referenceId == null) return "/";
        return switch (referenceType) {
            case POST -> "/posts/" + referenceId;
            case COMMENT -> "/posts/" + referenceId;
            case CHAT -> "/chat/" + referenceId;
            case INQUIRY -> "/inquiry/" + referenceId;
            case NOTICE -> "/notice/" + referenceId;
            case REPORT -> "/report/" + referenceId;
            case REVIEW -> "/mypage/reviews/" + referenceId;
        };
    }

    /**
     * 채팅방 알림 생성 또는 갱신 (채팅 알림용)
     * 알림이 있으면 그 행만 갱신하고, 없을 때만 upsert로 생성합니다.
     * 같은 채팅방에 메시지가 동시에 도착해도 (user_id, room_id, type) UNIQUE 제약으로 알림을 하나만 유지합니다.
     */
    @Transactional
    public void saveChatNotification(
            User user, NotificationType type, String title, String message, Long referenceId, Long roomId) {
        LocalDateTime now = LocalDateTime.now(clock);
        Notification notification = notificationRepository
                .findByUserAndRoomIdAndType(user, roomId, type)
                .map(existing -> {
                    existing.updateContent(message, now);
                    return existing;
                })
                .orElseGet(() -> insertChatNotification(user, type, title, message, referenceId, roomId, now));
        log.info(" 채팅 알림 저장 완료: {}", notification.getNotificationId());

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        // SSE로 실시간 푸시
                        sseEmitterService.sendToUser(user.getId(), notificationConverter.toListDTO(notification));
                        log.info(
                                "SSE 채팅 알림 전송: userId={}, notificationId={}",
                                user.getId(),
                                notification.getNotificationId());
                    } catch (Exception e) {
                        log.warn("SSE 채팅 알림 전송 실패: userId={}", user.getId(), e);
                    }
                    // Web Push 발송
                    try {
                        String url = buildNotificationUrl(ReferenceType.CHAT, referenceId);
                        webPushService.sendPush(user, notification.getTitle(), message, url, type.name());
                    } catch (Exception e) {
                        log.warn("Web Push 채팅 알림 발송 실패: userId={}", user.getId(), e);
                    }
                }
            });
        }
    }

    // 스냅샷에 없던 알림은 다른 트랜잭션이 먼저 만들었을 수 있으므로 upsert 뒤 잠금 조회로 최신 행을 읽음
    private Notification insertChatNotification(
            User user,
            NotificationType type,
            String title,
            String message,
            Long referenceId,
            Long roomId,
            LocalDateTime now) {
        notificationRepository.upsertChatNotification(
                user.getId(), type.name(), title, message, ReferenceType.CHAT.name(), referenceId, roomId, now);
        return notificationRepository
                .findForUpdateByUserAndRoomIdAndType(user, roomId, type)
                .orElseThrow();
    }

    /**
     * 알림 타입별 설정 확인
     */
    private boolean isNotificationEnabled(NotificationSettings settings, NotificationType type) {
        switch (type) {
            case COMMENT:
                return Boolean.TRUE.equals(settings.getCommentEnabled());
            case CHAT:
                return Boolean.TRUE.equals(settings.getChatEnabled());
            case INQUIRY_REPLY:
                return Boolean.TRUE.equals(settings.getInquiryReplyEnabled());
            case REPORT_RESULT:
                return Boolean.TRUE.equals(settings.getReportResultEnabled());
            case FAVORITE:
                return Boolean.TRUE.equals(settings.getFavoriteEnabled());
            case NOTICE:
                return Boolean.TRUE.equals(settings.getNoticeEnabled());
            case CATEGORY:
                return Boolean.TRUE.equals(settings.getCategoryEnabled());
            default:
                return true;
        }
    }
}

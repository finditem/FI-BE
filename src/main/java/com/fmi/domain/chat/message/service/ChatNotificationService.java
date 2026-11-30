package com.fmi.domain.chat.message.service;

import com.fmi.domain.chat.room.data.ChatRoom;
import com.fmi.domain.chat.room.repository.ChatRoomRepository;
import com.fmi.domain.notification.data.Notification;
import com.fmi.domain.notification.data.NotificationSettings;
import com.fmi.domain.notification.data.enums.NotificationType;
import com.fmi.domain.notification.data.enums.ReferenceType;
import com.fmi.domain.notification.repository.NotificationRepository;
import com.fmi.domain.notification.repository.NotificationSettingsRepository;
import com.fmi.domain.notification.service.NotificationDeliveryService;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.repository.UserRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ChatNotificationService {
    private final NotificationDeliveryService notificationDeliveryService;

    private final NotificationRepository notificationRepository;
    private final NotificationSettingsRepository notificationSettingsRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final UserRepository userRepository;

    /**
     * 채팅 알림을 갱신하거나 새로 생성합니다.
     * 게시글 ID를 referenceId로, 채팅방 ID를 roomId로 사용합니다.
     */
    public void saveOrUpdateChatNotification(
            User receiver, Long postId, Long roomId, String content, NotificationType type) {

        Optional<NotificationSettings> notificationSettings = notificationSettingsRepository.findByUser(receiver);

        if (notificationSettings.isPresent() && !notificationSettings.get().getChatEnabled()) {
            return;
        }

        String title = (type == NotificationType.CHAT_REMINDER) ? "확인하지 않은 채팅이 있어요." : "새로운 채팅이 도착했어요.";

        Optional<Notification> notification =
                notificationRepository.findByUserAndReferenceIdAndRoomIdAndType(receiver, postId, roomId, type);

        if (notification.isPresent()) {
            notificationDeliveryService.updateChatNotification(notification.get(), content);
        } else {
            notificationDeliveryService.createNotification(
                    receiver, type, title, content, ReferenceType.CHAT, postId, roomId);
        }
    }

    public void markAsReadOnEnter(Long roomId, Long userId) {
        chatRoomRepository.findById(roomId).ifPresent(chatRoom -> userRepository
                .findById(userId)
                .ifPresent(user -> markRoomNotificationsAsRead(user, chatRoom)));
    }

    /**
     * 채팅방의 CHAT/CHAT_REMINDER 알림을 읽음 처리합니다.
     * roomId가 없는 기존 알림은 같은 게시글의 알림으로 함께 처리합니다.
     */
    public void markRoomNotificationsAsRead(User user, ChatRoom chatRoom) {
        Long postId = chatRoom.isSourcePostDeleted() || chatRoom.getPost() == null
                ? chatRoom.getSourcePostId()
                : chatRoom.getPost().getId();
        List<Notification> notifications = notificationRepository.findUnreadChatNotificationsInRoom(
                user, chatRoom.getId(), postId, List.of(NotificationType.CHAT, NotificationType.CHAT_REMINDER));
        for (Notification n : notifications) {
            n.markAsRead();
        }
    }
}

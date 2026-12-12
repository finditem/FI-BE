package com.fmi.domain.notification.repository;

import com.fmi.domain.notification.data.Notification;
import com.fmi.domain.notification.data.enums.NotificationType;
import com.fmi.domain.user.user.data.User;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, Long> {

    // 사용자별 알림 목록 조회
    Page<Notification> findByUser(User user, Pageable pageable);

    // 읽지 않은 알림 목록
    Page<Notification> findByUserAndIsReadFalse(User user, Pageable pageable);

    // 읽지 않은 알림 개수
    long countByUserAndIsReadFalse(User user);

    // 사용자의 모든 알림 읽음 처리
    @Modifying
    @Query("UPDATE Notification n SET n.isRead = true WHERE n.user = :user AND n.isRead = false")
    int markAllAsRead(@Param("user") User user);

    // 사용자의 모든 알림 삭제
    void deleteByUser(User user);

    // 타입별 알림 조회
    Page<Notification> findByUserAndType(User user, NotificationType type, Pageable pageable);

    // 타입별 읽지 않은 알림 조회
    Page<Notification> findByUserAndTypeAndIsReadFalse(User user, NotificationType type, Pageable pageable);

    Optional<Notification> findByUserAndReferenceIdAndType(
            User receiver, Long referenceId, NotificationType notificationType);

    // 채팅 알림은 (user_id, room_id, type) UNIQUE 제약으로 채팅방마다 하나만 존재
    Optional<Notification> findByUserAndRoomIdAndType(User receiver, Long roomId, NotificationType notificationType);

    // upsert 직후 스냅샷과 관계없이 최신 행을 읽도록 잠금 조회 (upsert가 이미 같은 행을 잠그고 있음)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Notification> findForUpdateByUserAndRoomIdAndType(
            User receiver, Long roomId, NotificationType notificationType);

    // 채팅방 알림이 없을 때만 사용. 동시에 생성해도 UNIQUE 충돌 시 기존 행을 갱신해 하나로 유지
    // 기존 행 갱신에 쓰면 되돌린 INSERT 시도의 갭 락이 커밋까지 남아 다른 알림 INSERT를 막으므로 갱신 경로에는 쓰지 않음
    @Modifying(flushAutomatically = true)
    @Query(value = """
                    INSERT INTO notification
                        (user_id, type, title, message, reference_type, reference_id, room_id, is_read, created_at)
                    VALUES
                        (:userId, :type, :title, :message, :referenceType, :referenceId, :roomId, false, :createdAt)
                        AS incoming
                    ON DUPLICATE KEY UPDATE
                        message = incoming.message,
                        is_read = false,
                        created_at = incoming.created_at
                    """, nativeQuery = true)
    void upsertChatNotification(
            @Param("userId") Long userId,
            @Param("type") String type,
            @Param("title") String title,
            @Param("message") String message,
            @Param("referenceType") String referenceType,
            @Param("referenceId") Long referenceId,
            @Param("roomId") Long roomId,
            @Param("createdAt") LocalDateTime createdAt);

    // referenceId 기준 알림 읽음 처리용 (게시글, 문의, 공지 상세 조회)
    List<Notification> findAllByUserAndReferenceIdAndTypeIn(User user, Long referenceId, List<NotificationType> types);

    // 채팅방의 안 읽은 채팅 알림 조회 (roomId가 없는 기존 알림은 게시글 기준)
    @Query("""
            SELECT n FROM Notification n
            WHERE n.user = :user AND n.type IN :types AND n.isRead = false
              AND (n.roomId = :roomId OR (n.roomId IS NULL AND n.referenceId = :postId))
            """)
    List<Notification> findUnreadChatNotificationsInRoom(
            @Param("user") User user,
            @Param("roomId") Long roomId,
            @Param("postId") Long postId,
            @Param("types") List<NotificationType> types);

    // 커서 기반 조회 - 전체
    @Query("""
            SELECT n FROM Notification n
            WHERE n.user = :user
              AND (:cursor IS NULL OR n.notificationId < :cursor)
            ORDER BY n.notificationId DESC
            """)
    List<Notification> findByUserCursor(@Param("user") User user, @Param("cursor") Long cursor, Pageable pageable);

    // 커서 기반 조회 - 읽지 않은 알림
    @Query("""
            SELECT n FROM Notification n
            WHERE n.user = :user AND n.isRead = false
              AND (:cursor IS NULL OR n.notificationId < :cursor)
            ORDER BY n.notificationId DESC
            """)
    List<Notification> findByUserAndIsReadFalseCursor(
            @Param("user") User user, @Param("cursor") Long cursor, Pageable pageable);

    // 커서 기반 조회 - 타입별
    @Query("""
            SELECT n FROM Notification n
            WHERE n.user = :user AND n.type = :type
              AND (:cursor IS NULL OR n.notificationId < :cursor)
            ORDER BY n.notificationId DESC
            """)
    List<Notification> findByUserAndTypeCursor(
            @Param("user") User user,
            @Param("type") NotificationType type,
            @Param("cursor") Long cursor,
            Pageable pageable);

    // 커서 기반 조회 - 타입별 + 읽지 않은 알림
    @Query("""
            SELECT n FROM Notification n
            WHERE n.user = :user AND n.type = :type AND n.isRead = false
              AND (:cursor IS NULL OR n.notificationId < :cursor)
            ORDER BY n.notificationId DESC
            """)
    List<Notification> findByUserAndTypeAndIsReadFalseCursor(
            @Param("user") User user,
            @Param("type") NotificationType type,
            @Param("cursor") Long cursor,
            Pageable pageable);
}

-- 동시 생성으로 중복된 채팅 알림은 가장 최근 행만 남긴다. room_id가 없는 알림은 대상이 아니다.
DELETE n
FROM notification n
JOIN (
    SELECT user_id, room_id, type, MAX(notification_id) AS keep_id
    FROM notification
    WHERE room_id IS NOT NULL
    GROUP BY user_id, room_id, type
    HAVING COUNT(*) > 1
) AS duplicated
    ON n.user_id = duplicated.user_id
   AND n.room_id = duplicated.room_id
   AND n.type = duplicated.type
   AND n.notification_id <> duplicated.keep_id;

SET @finditem_notification_room_unique_ddl = (
    SELECT IF(
        COUNT(*) = 0,
        'ALTER TABLE notification ADD UNIQUE KEY uk_notification_user_room_type (user_id, room_id, type)',
        'SELECT 1'
    )
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'notification'
      AND index_name = 'uk_notification_user_room_type'
);

PREPARE finditem_notification_room_unique_statement FROM @finditem_notification_room_unique_ddl;
EXECUTE finditem_notification_room_unique_statement;
DEALLOCATE PREPARE finditem_notification_room_unique_statement;

package com.fmi.domain.chat.message.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fmi.domain.chat.room.data.ChatRoom;
import com.fmi.domain.chat.room.data.ChatRoomParticipant;
import com.fmi.domain.chat.room.repository.ChatRoomRepository;
import com.fmi.domain.notification.data.Notification;
import com.fmi.domain.notification.data.enums.NotificationType;
import com.fmi.domain.notification.data.enums.ReferenceType;
import com.fmi.domain.notification.repository.NotificationRepository;
import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.enums.Category;
import com.fmi.domain.post.post.data.enums.PostType;
import com.fmi.domain.post.post.data.enums.Radius;
import com.fmi.domain.post.post.repository.PostRepository;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.domain.user.user.repository.UserRepository;
import com.fmi.support.IntegrationTestSupport;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
@DisplayName("ChatNotificationService")
class ChatNotificationServiceTest extends IntegrationTestSupport {

    @Autowired
    private ChatNotificationService chatNotificationService;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private ChatRoomRepository chatRoomRepository;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    @Nested
    @DisplayName("채팅방 입장으로 알림을 읽음 처리할 때")
    class DescribeMarkAsReadOnEnter {

        @Test
        @DisplayName("입장한 채팅방의 채팅 알림과 리마인더 알림을 읽음 처리한다")
        void itMarksChatAndReminderNotificationsOfRoomAsRead() {
            // given
            User author = userRepository.save(User.builder()
                    .profile_img("")
                    .nickname("입장작성자")
                    .email("enter-author@test.com")
                    .password("password")
                    .role(Role.USER)
                    .build());
            User helper = userRepository.save(User.builder()
                    .profile_img("")
                    .nickname("입장상대")
                    .email("enter-helper@test.com")
                    .password("password")
                    .role(Role.USER)
                    .build());
            Post post = postRepository.save(Post.create(
                    "지갑을 잃어버렸어요",
                    "서울 성동구",
                    37.5422,
                    127.0549,
                    PostType.LOST,
                    Category.ELECTRONICS,
                    "검은색 지갑입니다.",
                    false,
                    LocalDateTime.of(2026, 9, 10, 10, 0),
                    Radius.DISTANCE_1000,
                    author));
            ChatRoom chatRoom = ChatRoom.builder()
                    .post(post)
                    .createdAt(LocalDateTime.of(2026, 9, 10, 11, 0))
                    .build();
            chatRoom.initFromPost(post);
            chatRoom.addParticipant(ChatRoomParticipant.builder().user(author).build());
            chatRoom.addParticipant(ChatRoomParticipant.builder().user(helper).build());
            chatRoomRepository.save(chatRoom);
            Notification chat = notificationRepository.save(Notification.builder()
                    .user(author)
                    .type(NotificationType.CHAT)
                    .title("새로운 채팅이 도착했어요.")
                    .message("안녕하세요")
                    .referenceType(ReferenceType.CHAT)
                    .referenceId(post.getId())
                    .roomId(chatRoom.getId())
                    .build());
            Notification reminder = notificationRepository.save(Notification.builder()
                    .user(author)
                    .type(NotificationType.CHAT_REMINDER)
                    .title("확인하지 않은 채팅이 있어요.")
                    .message("안녕하세요")
                    .referenceType(ReferenceType.CHAT)
                    .referenceId(post.getId())
                    .roomId(chatRoom.getId())
                    .build());

            // when
            chatNotificationService.markAsReadOnEnter(chatRoom.getId(), author.getId());
            entityManager.flush();
            entityManager.clear();

            // then
            assertThat(notificationRepository
                            .findById(chat.getNotificationId())
                            .orElseThrow()
                            .isRead())
                    .isTrue();
            assertThat(notificationRepository
                            .findById(reminder.getNotificationId())
                            .orElseThrow()
                            .isRead())
                    .isTrue();
        }

        @Nested
        @DisplayName("같은 게시글에 다른 채팅방이 있으면")
        class ContextWithOtherRoomOfSamePost {

            @Test
            @DisplayName("다른 채팅방의 채팅 알림은 안 읽음으로 유지한다")
            void itKeepsNotificationOfOtherRoomUnread() {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .nickname("다른방작성자")
                        .email("other-room-author@test.com")
                        .password("password")
                        .role(Role.USER)
                        .build());
                User firstHelper = userRepository.save(User.builder()
                        .profile_img("")
                        .nickname("첫번째상대")
                        .email("other-room-first@test.com")
                        .password("password")
                        .role(Role.USER)
                        .build());
                User secondHelper = userRepository.save(User.builder()
                        .profile_img("")
                        .nickname("두번째상대")
                        .email("other-room-second@test.com")
                        .password("password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "지갑을 잃어버렸어요",
                        "서울 성동구",
                        37.5422,
                        127.0549,
                        PostType.LOST,
                        Category.ELECTRONICS,
                        "검은색 지갑입니다.",
                        false,
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                ChatRoom enteredRoom = ChatRoom.builder()
                        .post(post)
                        .createdAt(LocalDateTime.of(2026, 9, 10, 11, 0))
                        .build();
                enteredRoom.initFromPost(post);
                enteredRoom.addParticipant(
                        ChatRoomParticipant.builder().user(author).build());
                enteredRoom.addParticipant(
                        ChatRoomParticipant.builder().user(firstHelper).build());
                chatRoomRepository.save(enteredRoom);
                ChatRoom otherRoom = ChatRoom.builder()
                        .post(post)
                        .createdAt(LocalDateTime.of(2026, 9, 10, 12, 0))
                        .build();
                otherRoom.initFromPost(post);
                otherRoom.addParticipant(
                        ChatRoomParticipant.builder().user(author).build());
                otherRoom.addParticipant(
                        ChatRoomParticipant.builder().user(secondHelper).build());
                chatRoomRepository.save(otherRoom);
                Notification enteredRoomChat = notificationRepository.save(Notification.builder()
                        .user(author)
                        .type(NotificationType.CHAT)
                        .title("새로운 채팅이 도착했어요.")
                        .message("첫 번째 방 메시지")
                        .referenceType(ReferenceType.CHAT)
                        .referenceId(post.getId())
                        .roomId(enteredRoom.getId())
                        .build());
                Notification otherRoomChat = notificationRepository.save(Notification.builder()
                        .user(author)
                        .type(NotificationType.CHAT)
                        .title("새로운 채팅이 도착했어요.")
                        .message("두 번째 방 메시지")
                        .referenceType(ReferenceType.CHAT)
                        .referenceId(post.getId())
                        .roomId(otherRoom.getId())
                        .build());

                // when
                chatNotificationService.markAsReadOnEnter(enteredRoom.getId(), author.getId());
                entityManager.flush();
                entityManager.clear();

                // then
                assertThat(notificationRepository
                                .findById(enteredRoomChat.getNotificationId())
                                .orElseThrow()
                                .isRead())
                        .isTrue();
                assertThat(notificationRepository
                                .findById(otherRoomChat.getNotificationId())
                                .orElseThrow()
                                .isRead())
                        .isFalse();
            }
        }

        @Nested
        @DisplayName("채팅방 정보가 없는 기존 알림이 있으면")
        class ContextWithLegacyNotificationWithoutRoom {

            @Test
            @DisplayName("같은 게시글의 기존 알림을 읽음 처리한다")
            void itMarksLegacyNotificationOfSamePostAsRead() {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .nickname("기존알림작성자")
                        .email("legacy-author@test.com")
                        .password("password")
                        .role(Role.USER)
                        .build());
                User helper = userRepository.save(User.builder()
                        .profile_img("")
                        .nickname("기존알림상대")
                        .email("legacy-helper@test.com")
                        .password("password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "지갑을 잃어버렸어요",
                        "서울 성동구",
                        37.5422,
                        127.0549,
                        PostType.LOST,
                        Category.ELECTRONICS,
                        "검은색 지갑입니다.",
                        false,
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                ChatRoom chatRoom = ChatRoom.builder()
                        .post(post)
                        .createdAt(LocalDateTime.of(2026, 9, 10, 11, 0))
                        .build();
                chatRoom.initFromPost(post);
                chatRoom.addParticipant(
                        ChatRoomParticipant.builder().user(author).build());
                chatRoom.addParticipant(
                        ChatRoomParticipant.builder().user(helper).build());
                chatRoomRepository.save(chatRoom);
                Notification legacyChat = notificationRepository.save(Notification.builder()
                        .user(author)
                        .type(NotificationType.CHAT)
                        .title("새로운 채팅이 도착했어요.")
                        .message("안녕하세요")
                        .referenceType(ReferenceType.CHAT)
                        .referenceId(post.getId())
                        .build());

                // when
                chatNotificationService.markAsReadOnEnter(chatRoom.getId(), author.getId());
                entityManager.flush();
                entityManager.clear();

                // then
                assertThat(notificationRepository
                                .findById(legacyChat.getNotificationId())
                                .orElseThrow()
                                .isRead())
                        .isTrue();
            }
        }
    }
}

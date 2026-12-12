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
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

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

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private Clock clock;

    @Nested
    @DisplayName("채팅 알림을 저장할 때")
    class DescribeSaveOrUpdateChatNotification {

        @Test
        @DisplayName("같은 채팅방의 알림이 있으면 새 메시지로 갱신하고 안 읽음으로 바꾼다")
        void itUpdatesExistingNotificationOfRoom() {
            // given
            User receiver = userRepository.save(User.builder()
                    .profile_img("")
                    .nickname("갱신수신자")
                    .email("upsert-receiver@test.com")
                    .password("password")
                    .role(Role.USER)
                    .build());
            Notification existing = notificationRepository.save(Notification.builder()
                    .user(receiver)
                    .type(NotificationType.CHAT)
                    .title("새로운 채팅이 도착했어요.")
                    .message("이전 메시지")
                    .referenceType(ReferenceType.CHAT)
                    .referenceId(920001L)
                    .roomId(920101L)
                    .build());
            existing.markAsRead();
            entityManager.flush();
            entityManager.clear();

            // when
            chatNotificationService.saveOrUpdateChatNotification(
                    receiver, 920001L, 920101L, "새 메시지", NotificationType.CHAT);
            entityManager.flush();
            entityManager.clear();

            // then
            Notification notification = notificationRepository
                    .findByUserAndRoomIdAndType(receiver, 920101L, NotificationType.CHAT)
                    .orElseThrow();
            assertThat(notification.getNotificationId()).isEqualTo(existing.getNotificationId());
            assertThat(notification.getMessage()).isEqualTo("새 메시지");
            assertThat(notification.isRead()).isFalse();
            assertThat(notification.getCreatedAt()).isEqualTo(LocalDateTime.now(clock));
        }

        @Nested
        @DisplayName("같은 채팅방에 메시지가 동시에 도착하면")
        class ContextWithConcurrentMessages {

            @Test
            @Transactional(propagation = Propagation.NOT_SUPPORTED)
            @DisplayName("모든 요청이 성공하고 알림을 하나만 남긴다")
            void itKeepsSingleNotification() throws Exception {
                // given
                User receiver = userRepository.save(User.builder()
                        .profile_img("")
                        .nickname("동시수신자")
                        .email("concurrent-chat-receiver@test.com")
                        .password("password")
                        .role(Role.USER)
                        .build());
                int requestCount = 8;
                ExecutorService executor = Executors.newFixedThreadPool(requestCount);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<?>> futures = new ArrayList<>();
                try {
                    for (int i = 0; i < requestCount; i++) {
                        String content = "동시 메시지 " + i;
                        futures.add(executor.submit(() -> {
                            start.await();
                            chatNotificationService.saveOrUpdateChatNotification(
                                    receiver, 920002L, 920102L, content, NotificationType.CHAT);
                            return null;
                        }));
                    }

                    // when
                    start.countDown();
                    List<Throwable> failures = new ArrayList<>();
                    for (Future<?> future : futures) {
                        try {
                            future.get();
                        } catch (ExecutionException e) {
                            failures.add(e.getCause());
                        }
                    }

                    // then
                    assertThat(failures).isEmpty();
                    assertThat(notificationRepository.findAll().stream()
                                    .filter(notification ->
                                            notification.getUser().getId().equals(receiver.getId()))
                                    .toList())
                            .singleElement()
                            .extracting(Notification::getRoomId, Notification::getType)
                            .containsExactly(920102L, NotificationType.CHAT);
                } finally {
                    executor.shutdownNow();
                    notificationRepository.deleteAll(notificationRepository.findAll().stream()
                            .filter(notification ->
                                    notification.getUser().getId().equals(receiver.getId()))
                            .toList());
                    userRepository.delete(receiver);
                }
            }
        }

        @Nested
        @DisplayName("다른 채팅방의 알림 갱신이 아직 커밋되지 않았으면")
        class ContextWithUncommittedUpdateOfAnotherRoom {

            @Test
            @Transactional(propagation = Propagation.NOT_SUPPORTED)
            @DisplayName("다른 채팅방 알림의 갱신과 생성은 기다리지 않는다")
            void itDoesNotBlockOtherRooms() throws Exception {
                // given
                User holder = saveUser("갱신보류자", "holding-chat-receiver@test.com");
                User other = saveUser("다른방수신자", "other-room-chat-receiver@test.com");
                saveExistingChatNotification(holder, 920003L, 920103L);
                saveExistingChatNotification(other, 920004L, 920104L);
                ExecutorService executor = Executors.newFixedThreadPool(2);
                CountDownLatch updated = new CountDownLatch(1);
                CountDownLatch release = new CountDownLatch(1);
                try {
                    executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                        chatNotificationService.saveOrUpdateChatNotification(
                                holder, 920003L, 920103L, "커밋 전 메시지", NotificationType.CHAT);
                        entityManager.flush();
                        updated.countDown();
                        try {
                            release.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }));
                    assertThat(updated.await(5, TimeUnit.SECONDS)).isTrue();

                    // when
                    Future<?> otherRooms = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                        chatNotificationService.saveOrUpdateChatNotification(
                                other, 920004L, 920104L, "다른 방 메시지", NotificationType.CHAT);
                        chatNotificationService.saveOrUpdateChatNotification(
                                other, 920005L, 920105L, "새 방 메시지", NotificationType.CHAT);
                    }));

                    // then
                    otherRooms.get(5, TimeUnit.SECONDS);
                    assertThat(notificationRepository.findByUserAndRoomIdAndType(other, 920104L, NotificationType.CHAT))
                            .get()
                            .extracting(Notification::getMessage)
                            .isEqualTo("다른 방 메시지");
                    assertThat(notificationRepository.findByUserAndRoomIdAndType(other, 920105L, NotificationType.CHAT))
                            .isPresent();
                } finally {
                    release.countDown();
                    executor.shutdown();
                    executor.awaitTermination(10, TimeUnit.SECONDS);
                    notificationRepository.deleteAll(notificationRepository.findAll().stream()
                            .filter(notification ->
                                    notification.getUser().getId().equals(holder.getId())
                                            || notification.getUser().getId().equals(other.getId()))
                            .toList());
                    userRepository.deleteAll(List.of(holder, other));
                }
            }

            private User saveUser(String nickname, String email) {
                return userRepository.save(User.builder()
                        .profile_img("")
                        .nickname(nickname)
                        .email(email)
                        .password("password")
                        .role(Role.USER)
                        .build());
            }

            private void saveExistingChatNotification(User receiver, Long postId, Long roomId) {
                notificationRepository.save(Notification.builder()
                        .user(receiver)
                        .type(NotificationType.CHAT)
                        .title("새로운 채팅이 도착했어요.")
                        .message("이전 메시지")
                        .referenceType(ReferenceType.CHAT)
                        .referenceId(postId)
                        .roomId(roomId)
                        .build());
            }
        }
    }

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

package com.fmi.domain.chat.message.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fmi.domain.chat.message.web.dto.request.ChatMessageRequest.SendMessageRequest;
import com.fmi.domain.chat.room.data.ChatRoom;
import com.fmi.domain.chat.room.data.ChatRoomParticipant;
import com.fmi.domain.chat.room.repository.ChatRoomRepository;
import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.enums.Category;
import com.fmi.domain.post.post.data.enums.PostType;
import com.fmi.domain.post.post.data.enums.Radius;
import com.fmi.domain.post.post.repository.PostRepository;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.domain.user.user.repository.UserRepository;
import com.fmi.support.IntegrationTestSupport;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

// 메시지 전송 트랜잭션부터 채팅 알림 저장까지 실제 DB로 확인한다. 동시 처리를 확인하려고 커밋하며, 만든 데이터는 직접 지운다.
@DisplayName("채팅 메시지 전송과 채팅 알림")
class ChatMessageNotificationIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private ChatMessageService chatMessageService;

    @Autowired
    private ChatRoomRepository chatRoomRepository;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Fixture> fixtures = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Fixture fixture : fixtures) {
            jdbcTemplate.update("DELETE FROM notification WHERE room_id = ?", fixture.roomId());
            jdbcTemplate.update("DELETE FROM chat_room_participant WHERE chat_room_id = ?", fixture.roomId());
            jdbcTemplate.update("DELETE FROM chat_message WHERE chat_room_id = ?", fixture.roomId());
            jdbcTemplate.update("DELETE FROM chat_room WHERE id = ?", fixture.roomId());
            jdbcTemplate.update("DELETE FROM post WHERE id = ?", fixture.postId());
            jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", fixture.receiverId(), fixture.senderId());
        }
        fixtures.clear();
    }

    @Nested
    @DisplayName("방 밖에 있는 상대에게 알림이 없는 채팅방에서 메시지를 보낼 때")
    class DescribeSendMessageToAbsentReceiver {

        @Test
        @DisplayName("연달아 보내면 메시지는 모두 저장되고 알림 하나에 마지막 메시지가 남는다")
        void itKeepsSingleNotificationWithLatestMessage() {
            // given
            Fixture fixture = createRoom("seq");

            // when
            chatMessageService.sendMessage(fixture.roomId(), fixture.senderId(), new SendMessageRequest("첫 번째"));
            chatMessageService.sendMessage(fixture.roomId(), fixture.senderId(), new SendMessageRequest("두 번째"));

            // then
            assertThat(countMessages(fixture)).isEqualTo(2);
            List<Map<String, Object>> notifications = findChatNotifications(fixture);
            assertThat(notifications).hasSize(1);
            assertThat(notifications.get(0).get("message")).isEqualTo("두 번째");
            assertThat(notifications.get(0).get("is_read")).isEqualTo(false);
        }

        @Test
        @DisplayName("동시에 보내도 메시지는 모두 저장되고 알림은 하나만 남는다")
        void itSavesAllMessagesWhenSentConcurrently() throws Exception {
            // given
            int roomCount = 5;
            List<Fixture> rooms = new ArrayList<>();
            for (int i = 0; i < roomCount; i++) {
                rooms.add(createRoom("con" + i));
            }
            ExecutorService executor = Executors.newFixedThreadPool(2);
            List<Throwable> failures = new ArrayList<>();
            try {
                for (Fixture fixture : rooms) {
                    CountDownLatch start = new CountDownLatch(1);
                    List<Future<?>> futures = new ArrayList<>();
                    for (int i = 0; i < 2; i++) {
                        String content = "동시 메시지 " + i;
                        futures.add(executor.submit(() -> {
                            start.await();
                            chatMessageService.sendMessage(
                                    fixture.roomId(), fixture.senderId(), new SendMessageRequest(content));
                            return null;
                        }));
                    }

                    // when
                    start.countDown();
                    for (Future<?> future : futures) {
                        try {
                            future.get(10, TimeUnit.SECONDS);
                        } catch (ExecutionException e) {
                            failures.add(e.getCause());
                        }
                    }
                }
            } finally {
                executor.shutdownNow();
            }

            // then
            assertThat(failures).isEmpty();
            for (Fixture fixture : rooms) {
                assertThat(countMessages(fixture)).isEqualTo(2);
                assertThat(findChatNotifications(fixture)).hasSize(1);
            }
        }
    }

    private Fixture createRoom(String key) {
        Fixture fixture = transactionTemplate.execute(status -> {
            User receiver = userRepository.save(User.builder()
                    .profile_img("")
                    .nickname("수신" + key)
                    .email("send-receiver-" + key + "@test.com")
                    .password("password")
                    .role(Role.USER)
                    .build());
            User sender = userRepository.save(User.builder()
                    .profile_img("")
                    .nickname("발신" + key)
                    .email("send-sender-" + key + "@test.com")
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
                    receiver));
            ChatRoom chatRoom = ChatRoom.builder()
                    .post(post)
                    .createdAt(LocalDateTime.of(2026, 9, 10, 11, 0))
                    .build();
            chatRoom.initFromPost(post);
            chatRoom.addParticipant(ChatRoomParticipant.builder().user(receiver).build());
            chatRoom.addParticipant(ChatRoomParticipant.builder().user(sender).build());
            chatRoomRepository.save(chatRoom);
            return new Fixture(chatRoom.getId(), post.getId(), receiver.getId(), sender.getId());
        });
        fixtures.add(fixture);
        return fixture;
    }

    private long countMessages(Fixture fixture) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM chat_message WHERE chat_room_id = ?", Long.class, fixture.roomId());
    }

    private List<Map<String, Object>> findChatNotifications(Fixture fixture) {
        return jdbcTemplate.queryForList(
                "SELECT message, is_read FROM notification WHERE user_id = ? AND room_id = ? AND type = 'CHAT'",
                fixture.receiverId(),
                fixture.roomId());
    }

    private record Fixture(Long roomId, Long postId, Long receiverId, Long senderId) {}
}

package com.fmi.domain.post.post.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import com.fmi.domain.chat.room.data.ChatRoom;
import com.fmi.domain.chat.room.repository.ChatRoomRepository;
import com.fmi.domain.post.comment.data.Comment;
import com.fmi.domain.post.comment.repository.CommentRepository;
import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.PostImage;
import com.fmi.domain.post.post.data.PostTranslation;
import com.fmi.domain.post.post.data.enums.Category;
import com.fmi.domain.post.post.data.enums.ImageType;
import com.fmi.domain.post.post.data.enums.PostType;
import com.fmi.domain.post.post.data.enums.Radius;
import com.fmi.domain.post.post.repository.PostImageRepository;
import com.fmi.domain.post.post.repository.PostRepository;
import com.fmi.domain.post.post.repository.PostTranslationRepository;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.LanguageCode;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.domain.user.user.repository.UserRepository;
import com.fmi.support.IntegrationTestSupport;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@DisplayName("PostCleanupScheduler")
class PostCleanupSchedulerTest extends IntegrationTestSupport {

    @Autowired
    private PostCleanupScheduler postCleanupScheduler;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private PostImageRepository postImageRepository;

    @Autowired
    private PostTranslationRepository postTranslationRepository;

    @Autowired
    private CommentRepository commentRepository;

    @Autowired
    private ChatRoomRepository chatRoomRepository;

    @Nested
    @DisplayName("삭제한 지 30일이 지난 게시글을 정리할 때")
    class DescribeCleanupDeletedPosts {

        @Test
        @DisplayName("답글과 번역을 함께 삭제하고 채팅방에는 게시글 정보를 남긴다")
        void itDeletesRepliesAndTranslationsAndKeepsChatRooms() {
            // given: 직접 삭제해 채팅방에 정보가 복사된 게시글과, 탈퇴로 삭제해 복사되지 않은 게시글
            User author = userRepository.save(User.builder()
                    .profile_img("")
                    .email("cleanup-author@test.com")
                    .nickname("정리작성자")
                    .password("test-password")
                    .role(Role.USER)
                    .build());
            Post deletedPost = Post.create(
                    "직접 삭제",
                    "서울",
                    37.54,
                    127.05,
                    PostType.LOST,
                    Category.WALLET,
                    "내용",
                    false,
                    LocalDateTime.now(),
                    Radius.DISTANCE_1000,
                    author);
            Post withdrawnPost = Post.create(
                    "탈퇴 삭제",
                    "부산",
                    35.17,
                    129.07,
                    PostType.FOUND,
                    Category.BAG,
                    "내용",
                    false,
                    LocalDateTime.now(),
                    Radius.DISTANCE_1000,
                    author);
            deletedPost.softDelete(LocalDateTime.now().minusDays(31));
            withdrawnPost.softDelete(LocalDateTime.now().minusDays(31));
            postRepository.saveAll(List.of(deletedPost, withdrawnPost));

            List<Long> commentIds = new ArrayList<>();
            Comment parent = null;
            for (int depth = 0; depth <= 3; depth++) {
                parent = commentRepository.save(Comment.createComment(author, deletedPost, "댓글", parent));
                commentIds.add(parent.getId());
            }
            Long translationId = postTranslationRepository
                    .save(PostTranslation.create(deletedPost, LanguageCode.EN, "title", "content", "hash"))
                    .getId();
            postImageRepository.save(PostImage.create(
                    "https://example.com/origin.png",
                    "https://example.com/thumb.png",
                    ImageType.THUMBNAIL,
                    withdrawnPost));

            ChatRoom copiedRoom = ChatRoom.builder()
                    .post(deletedPost)
                    .createdAt(LocalDateTime.now())
                    .build();
            copiedRoom.snapshotFromPost(deletedPost, "https://example.com/copied.png");
            ChatRoom uncopiedRoom = ChatRoom.builder()
                    .post(withdrawnPost)
                    .createdAt(LocalDateTime.now())
                    .build();
            chatRoomRepository.saveAll(List.of(copiedRoom, uncopiedRoom));

            // when
            postCleanupScheduler.cleanupDeletedPosts();

            // then
            assertThat(postRepository.findAllById(List.of(deletedPost.getId(), withdrawnPost.getId())))
                    .isEmpty();
            assertThat(commentRepository.findAllById(commentIds)).isEmpty();
            assertThat(postTranslationRepository.findById(translationId)).isEmpty();

            ChatRoom copied = chatRoomRepository.findById(copiedRoom.getId()).orElseThrow();
            assertThat(copied.getPost()).isNull();
            assertThat(copied.getSourceThumbnailUrl()).isEqualTo("https://example.com/copied.png");

            ChatRoom uncopied =
                    chatRoomRepository.findById(uncopiedRoom.getId()).orElseThrow();
            assertThat(uncopied.getPost()).isNull();
            assertThat(uncopied.isSourcePostDeleted()).isTrue();
            assertThat(uncopied.getSourcePostId()).isEqualTo(withdrawnPost.getId());
            assertThat(uncopied.getSourceTitle()).isEqualTo("탈퇴 삭제");
            assertThat(uncopied.getSourceThumbnailUrl()).isEqualTo("https://example.com/thumb.png");
        }
    }
}

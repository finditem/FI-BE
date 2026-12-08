package com.fmi.domain.post.comment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.fmi.domain.post.comment.web.dto.request.CommentCreateRequest;
import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.enums.Category;
import com.fmi.domain.post.post.data.enums.PostType;
import com.fmi.domain.post.post.data.enums.Radius;
import com.fmi.domain.post.post.repository.PostRepository;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.domain.user.user.repository.UserRepository;
import com.fmi.global.apiPayload.code.status.ErrorStatus;
import com.fmi.global.apiPayload.exception.GeneralException;
import com.fmi.support.IntegrationTestSupport;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;

@DisplayName("CommentService")
class CommentServiceTest extends IntegrationTestSupport {
    @Autowired
    private CommentService commentService;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Nested
    @DisplayName("게시글에 댓글을 작성할 때")
    class DescribeCreateCommentByPost {
        @Test
        @DisplayName("같은 게시글에 댓글이 동시에 작성되면 데드락 없이 작성한 수만큼 댓글 수를 늘린다")
        void itIncreasesCommentCountForConcurrentComments() {
            // given
            User user = userRepository.save(User.builder()
                    .profile_img("")
                    .nickname("동시댓글회원")
                    .email("comment-concurrent-create@test.com")
                    .password("password")
                    .role(Role.USER)
                    .build());
            UserDetails principal = org.springframework.security.core.userdetails.User.withUsername(user.getEmail())
                    .password("password")
                    .authorities("ROLE_USER")
                    .build();
            Post post = postRepository.saveAndFlush(Post.create(
                    "검은 지갑",
                    "서울 성동구",
                    37.5422,
                    127.0549,
                    PostType.LOST,
                    Category.WALLET,
                    "지갑 분실",
                    false,
                    LocalDateTime.of(2026, 9, 10, 10, 0),
                    Radius.DISTANCE_1000,
                    user));
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(4);
            try {
                // when
                List<Future<?>> requests = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    requests.add(executor.submit(() -> {
                        start.await();
                        commentService.createCommentByPost(
                                new CommentCreateRequest(post.getId(), "제 지갑 같아요", null),
                                principal,
                                post.getId(),
                                List.of());
                        return null;
                    }));
                }
                start.countDown();

                // then
                assertThatCode(() -> {
                            for (Future<?> request : requests) {
                                request.get();
                            }
                        })
                        .doesNotThrowAnyException();
                assertThat(jdbcTemplate.queryForObject(
                                "SELECT comment_count FROM post WHERE id = ?", Long.class, post.getId()))
                        .isEqualTo(4L);
            } finally {
                executor.shutdownNow();
                jdbcTemplate.update("DELETE FROM comment WHERE post_id = ?", post.getId());
                jdbcTemplate.update("DELETE FROM post WHERE id = ?", post.getId());
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());
            }
        }
    }

    @Nested
    @DisplayName("댓글을 삭제할 때")
    class DescribeDeleteComment {
        @Test
        @DisplayName("같은 댓글을 동시에 삭제하면 한 요청만 성공하고 댓글 수를 1만 줄인다")
        void itDecreasesCommentCountOnceForConcurrentDeletes() {
            // given
            User user = userRepository.save(User.builder()
                    .profile_img("")
                    .nickname("동시삭제회원")
                    .email("comment-concurrent-delete@test.com")
                    .password("password")
                    .role(Role.USER)
                    .build());
            UserDetails principal = org.springframework.security.core.userdetails.User.withUsername(user.getEmail())
                    .password("password")
                    .authorities("ROLE_USER")
                    .build();
            Post post = postRepository.saveAndFlush(Post.create(
                    "검은 지갑",
                    "서울 성동구",
                    37.5422,
                    127.0549,
                    PostType.LOST,
                    Category.WALLET,
                    "지갑 분실",
                    false,
                    LocalDateTime.of(2026, 9, 10, 10, 0),
                    Radius.DISTANCE_1000,
                    user));
            commentService.createCommentByPost(
                    new CommentCreateRequest(post.getId(), "제 지갑 같아요", null), principal, post.getId(), List.of());
            Long commentId = jdbcTemplate.queryForObject(
                    "SELECT comment_id FROM comment WHERE post_id = ?", Long.class, post.getId());
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(4);
            try {
                // when
                List<Future<?>> requests = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    requests.add(executor.submit(() -> {
                        start.await();
                        commentService.deleteComment(commentId, principal);
                        return null;
                    }));
                }
                start.countDown();

                // then
                List<Object> errorCodes = new ArrayList<>();
                int succeeded = 0;
                for (Future<?> request : requests) {
                    try {
                        request.get();
                        succeeded++;
                    } catch (ExecutionException exception) {
                        errorCodes.add(((GeneralException) exception.getCause()).getCode());
                    }
                }
                assertThat(succeeded).isEqualTo(1);
                assertThat(errorCodes).containsOnly(ErrorStatus._COMMENT_ALREADY_DELETED);
                assertThat(jdbcTemplate.queryForObject(
                                "SELECT comment_count FROM post WHERE id = ?", Long.class, post.getId()))
                        .isZero();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            } finally {
                executor.shutdownNow();
                jdbcTemplate.update("DELETE FROM comment WHERE post_id = ?", post.getId());
                jdbcTemplate.update("DELETE FROM post WHERE id = ?", post.getId());
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());
            }
        }
    }
}

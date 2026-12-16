package com.fmi.domain.post.post.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.PostTranslation;
import com.fmi.domain.post.post.data.enums.Category;
import com.fmi.domain.post.post.data.enums.PostType;
import com.fmi.domain.post.post.data.enums.Radius;
import com.fmi.domain.post.post.repository.PostRepository;
import com.fmi.domain.post.post.repository.PostTranslationRepository;
import com.fmi.domain.post.post.web.dto.request.PostUpdateRequest;
import com.fmi.domain.post.post.web.dto.response.PostTranslationResponse;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.LanguageCode;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.domain.user.user.repository.UserRepository;
import com.fmi.external.translation.client.TranslationClient;
import com.fmi.support.IntegrationTestSupport;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@DisplayName("PostTranslationService")
class PostTranslationServiceIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private PostTranslationService postTranslationService;

    @Autowired
    private PostService postService;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private PostTranslationRepository postTranslationRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private DataSource dataSource;

    // DeepL 응답 시점을 테스트가 조절해야 하므로 외부 번역 클라이언트만 대체한다.
    @MockitoBean
    private TranslationClient translationClient;

    @Nested
    @DisplayName("게시글 번역을 조회할 때")
    class DescribeGetOrTranslate {

        @Nested
        @DisplayName("저장된 번역의 원문이 현재 게시글과 같으면")
        class ContextWhenCachedTranslationIsCurrent {

            @Test
            @DisplayName("DeepL을 호출하지 않고 저장된 번역을 반환한다")
            void itReturnsCachedTranslationWithoutCallingDeepL() {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .email("cached-translation@test.com")
                        .nickname("번역캐시작성자")
                        .password("test-password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "우산 분실",
                        "서울",
                        37.54,
                        127.05,
                        PostType.LOST,
                        Category.ETC,
                        "저장된 번역 본문",
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                doAnswer(invocation -> "[KO] " + invocation.getArgument(0, String.class))
                        .when(translationClient)
                        .translate(anyString(), any());
                postTranslationService.getOrTranslate(post.getId(), null);
                clearInvocations(translationClient);

                // when
                PostTranslationResponse response = postTranslationService.getOrTranslate(post.getId(), null);

                // then
                assertThat(response.getPostId()).isEqualTo(post.getId());
                assertThat(response.getTranslatedContent()).isEqualTo("[KO] 저장된 번역 본문");
                verify(translationClient, never()).translate(anyString(), any());
            }
        }

        @Nested
        @DisplayName("번역이 진행되는 동안 게시글 본문이 수정되면")
        class ContextWhenPostUpdatedDuringTranslation {

            @Test
            @DisplayName("다음 번역 조회는 수정된 본문의 번역을 반환한다")
            void itReturnsTranslationOfUpdatedContent() throws Exception {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .email("stale-translation@test.com")
                        .nickname("번역경합작성자")
                        .password("test-password")
                        .role(Role.USER)
                        .preferredLanguage(LanguageCode.EN)
                        .build());
                Post post = postRepository.save(Post.create(
                        "지갑 분실",
                        "서울",
                        37.54,
                        127.05,
                        PostType.LOST,
                        Category.WALLET,
                        "수정 전 본문입니다",
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                UserDetails principal = org.springframework.security.core.userdetails.User.withUsername(
                                author.getEmail())
                        .password("test-password")
                        .roles("USER")
                        .build();

                CountDownLatch translationStarted = new CountDownLatch(1);
                CountDownLatch releaseTranslation = new CountDownLatch(1);
                AtomicBoolean blockFirstCall = new AtomicBoolean(true);
                doAnswer(invocation -> {
                            if (blockFirstCall.compareAndSet(true, false)) {
                                translationStarted.countDown();
                                releaseTranslation.await(10, TimeUnit.SECONDS);
                            }
                            return "[EN] " + invocation.getArgument(0, String.class);
                        })
                        .when(translationClient)
                        .translate(anyString(), any());

                ExecutorService executor = Executors.newSingleThreadExecutor();
                try {
                    Future<PostTranslationResponse> inFlight =
                            executor.submit(() -> postTranslationService.getOrTranslate(post.getId(), principal));
                    assertThat(translationStarted.await(10, TimeUnit.SECONDS)).isTrue();

                    // when: DeepL 응답을 기다리는 동안 작성자가 본문을 수정해 commit한다
                    postService.updatePost(
                            post.getId(),
                            new PostUpdateRequest(
                                    null, null, null, null, null, null, "수정 후 본문입니다", null, null, null, null),
                            principal,
                            null);
                    releaseTranslation.countDown();
                    inFlight.get(10, TimeUnit.SECONDS);

                    PostTranslationResponse afterUpdate =
                            postTranslationService.getOrTranslate(post.getId(), principal);

                    // then
                    assertThat(afterUpdate.getTranslatedContent()).isEqualTo("[EN] 수정 후 본문입니다");
                } finally {
                    releaseTranslation.countDown();
                    executor.shutdownNow();
                }
            }
        }

        @Nested
        @DisplayName("저장된 번역이 없는 게시글에 첫 요청이 동시에 들어오면")
        class ContextWhenFirstRequestsRace {

            @Test
            @DisplayName("모든 요청이 번역을 반환하고 번역은 한 행만 저장한다")
            void itReturnsTranslationToAllRequestsAndStoresOneRow() throws Exception {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .email("first-race@test.com")
                        .nickname("첫번역경합작성자")
                        .password("test-password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "카드 분실",
                        "서울",
                        37.54,
                        127.05,
                        PostType.LOST,
                        Category.CARD,
                        "동시 첫 번역 본문",
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));

                int requestCount = 2;
                CountDownLatch allInTranslation = new CountDownLatch(requestCount);
                doAnswer(invocation -> {
                            // 모든 요청이 캐시 조회를 지나 DeepL 호출까지 들어온 뒤 함께 진행시킨다
                            allInTranslation.countDown();
                            allInTranslation.await(10, TimeUnit.SECONDS);
                            return "[KO] " + invocation.getArgument(0, String.class);
                        })
                        .when(translationClient)
                        .translate(anyString(), any());

                ExecutorService executor = Executors.newFixedThreadPool(requestCount);
                try {
                    // when
                    List<CompletableFuture<Object>> results = new ArrayList<>();
                    for (int i = 0; i < requestCount; i++) {
                        results.add(CompletableFuture.supplyAsync(
                                () -> {
                                    try {
                                        return postTranslationService.getOrTranslate(post.getId(), null);
                                    } catch (RuntimeException failure) {
                                        return failure;
                                    }
                                },
                                executor));
                    }
                    List<Object> outcomes =
                            results.stream().map(CompletableFuture::join).toList();

                    // then
                    assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome)
                            .isInstanceOfSatisfying(PostTranslationResponse.class, response -> assertThat(
                                            response.getTranslatedContent())
                                    .isEqualTo("[KO] 동시 첫 번역 본문")));
                    List<PostTranslation> stored = postTranslationRepository.findAllByPost_Id(post.getId());
                    assertThat(stored).hasSize(1);
                } finally {
                    executor.shutdownNow();
                }
            }
        }

        @Nested
        @DisplayName("동시 저장이 아닌 이유로 번역 저장이 실패하면")
        class ContextWhenSaveFailsForOtherReason {

            @Test
            @DisplayName("DataIntegrityViolationException을 그대로 던지고 번역을 저장하지 않는다")
            void itRethrowsDataIntegrityViolationException() {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .email("too-long-translation@test.com")
                        .nickname("길이초과작성자")
                        .password("test-password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "모자 분실",
                        "서울",
                        37.54,
                        127.05,
                        PostType.LOST,
                        Category.ETC,
                        "길이 초과 본문",
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                // 번역 제목 컬럼(varchar(100))보다 긴 번역 결과
                doAnswer(invocation -> "T".repeat(101)).when(translationClient).translate(anyString(), any());

                // when & then
                assertThatThrownBy(() -> postTranslationService.getOrTranslate(post.getId(), null))
                        .isInstanceOf(DataIntegrityViolationException.class);
                assertThat(postTranslationRepository.findAllByPost_Id(post.getId()))
                        .isEmpty();
            }
        }

        @Nested
        @DisplayName("저장된 번역이 없어 DeepL을 호출하면")
        class ContextWhenCallingDeepL {

            @Test
            @DisplayName("DeepL 응답을 기다리는 동안 DB transaction을 열어 두지 않는다")
            void itDoesNotHoldTransactionWhileWaitingForDeepL() {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .email("no-transaction@test.com")
                        .nickname("트랜잭션작성자")
                        .password("test-password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "가방 분실",
                        "서울",
                        37.54,
                        127.05,
                        PostType.LOST,
                        Category.ETC,
                        "트랜잭션 확인 본문",
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                List<Boolean> transactionActiveDuringCall = new ArrayList<>();
                doAnswer(invocation -> {
                            transactionActiveDuringCall.add(
                                    TransactionSynchronizationManager.isActualTransactionActive());
                            return "[KO] " + invocation.getArgument(0, String.class);
                        })
                        .when(translationClient)
                        .translate(anyString(), any());

                // when
                postTranslationService.getOrTranslate(post.getId(), null);

                // then
                assertThat(transactionActiveDuringCall).isNotEmpty().containsOnly(false);
            }
        }

        @Nested
        @DisplayName("다른 요청이 같은 옛 번역을 먼저 지우는 중이면")
        class ContextWhenStaleTranslationIsDeletedConcurrently {

            @Test
            @DisplayName("오류 없이 현재 본문의 번역을 반환하고 저장한다")
            void itReturnsCurrentTranslationWithoutError() throws Exception {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .email("stale-delete-race@test.com")
                        .nickname("삭제경합작성자")
                        .password("test-password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "열쇠 분실",
                        "서울",
                        37.54,
                        127.05,
                        PostType.LOST,
                        Category.ETC,
                        "현재 본문",
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                PostTranslation stale = postTranslationRepository.save(
                        PostTranslation.create(post, LanguageCode.KO, "[KO] 옛 제목", "[KO] 옛 본문", "stale-hash"));
                doAnswer(invocation -> "[KO] " + invocation.getArgument(0, String.class))
                        .when(translationClient)
                        .translate(anyString(), any());

                ExecutorService executor = Executors.newSingleThreadExecutor();
                try (Connection otherRequest = dataSource.getConnection()) {
                    // 다른 요청이 같은 옛 번역을 먼저 지우고 아직 commit하지 않은 상태를 만든다
                    otherRequest.setAutoCommit(false);
                    try (PreparedStatement delete =
                            otherRequest.prepareStatement("DELETE FROM post_translation WHERE id = ?")) {
                        delete.setLong(1, stale.getId());
                        delete.executeUpdate();
                    }

                    // when
                    Future<PostTranslationResponse> request =
                            executor.submit(() -> postTranslationService.getOrTranslate(post.getId(), null));
                    boolean requestWaitsForLock = false;
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                    while (!requestWaitsForLock && System.nanoTime() < deadline) {
                        try (Connection monitor = dataSource.getConnection();
                                Statement statement = monitor.createStatement();
                                ResultSet lockWaits =
                                        statement.executeQuery("SELECT COUNT(*) FROM information_schema.PROCESSLIST "
                                                + "WHERE command = 'Query' AND info LIKE 'delete%post_translation%'")) {
                            lockWaits.next();
                            requestWaitsForLock = lockWaits.getInt(1) > 0;
                        }
                        Thread.sleep(20);
                    }
                    assertThat(requestWaitsForLock).isTrue();
                    otherRequest.commit();
                    PostTranslationResponse response = request.get(10, TimeUnit.SECONDS);

                    // then
                    assertThat(response.getTranslatedContent()).isEqualTo("[KO] 현재 본문");
                    assertThat(postTranslationRepository.findAllByPost_Id(post.getId()))
                            .extracting(PostTranslation::getTranslatedContent)
                            .containsExactly("[KO] 현재 본문");
                } finally {
                    executor.shutdownNow();
                }
            }
        }
    }

    @Nested
    @DisplayName("게시글 수정으로 옛 번역을 지울 때")
    class DescribeInvalidateStaleTranslations {

        @Nested
        @DisplayName("다른 요청이 같은 옛 번역을 먼저 지우는 중이면")
        class ContextWhenStaleTranslationIsDeletedConcurrently {

            @Test
            @DisplayName("게시글 수정을 오류 없이 commit한다")
            void itCommitsPostUpdateWithoutError() throws Exception {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .email("invalidate-delete-race@test.com")
                        .nickname("무효화경합작성자")
                        .password("test-password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "안경 분실",
                        "서울",
                        37.54,
                        127.05,
                        PostType.LOST,
                        Category.ETC,
                        "수정 전 본문",
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                UserDetails principal = org.springframework.security.core.userdetails.User.withUsername(
                                author.getEmail())
                        .password("test-password")
                        .roles("USER")
                        .build();
                doAnswer(invocation -> "[KO] " + invocation.getArgument(0, String.class))
                        .when(translationClient)
                        .translate(anyString(), any());
                postTranslationService.getOrTranslate(post.getId(), null);
                Long translationId = postTranslationRepository
                        .findAllByPost_Id(post.getId())
                        .get(0)
                        .getId();

                ExecutorService executor = Executors.newSingleThreadExecutor();
                try (Connection otherRequest = dataSource.getConnection()) {
                    // 다른 요청이 같은 번역을 먼저 지우고 아직 commit하지 않은 상태를 만든다
                    otherRequest.setAutoCommit(false);
                    try (PreparedStatement delete =
                            otherRequest.prepareStatement("DELETE FROM post_translation WHERE id = ?")) {
                        delete.setLong(1, translationId);
                        delete.executeUpdate();
                    }

                    // when
                    Future<?> update = executor.submit(() -> postService.updatePost(
                            post.getId(),
                            new PostUpdateRequest(
                                    null, null, null, null, null, null, "수정 후 본문", null, null, null, null),
                            principal,
                            null));
                    boolean updateWaitsForLock = false;
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                    while (!updateWaitsForLock && System.nanoTime() < deadline) {
                        try (Connection monitor = dataSource.getConnection();
                                Statement statement = monitor.createStatement();
                                ResultSet lockWaits =
                                        statement.executeQuery("SELECT COUNT(*) FROM information_schema.PROCESSLIST "
                                                + "WHERE command = 'Query' AND info LIKE 'delete%post_translation%'")) {
                            lockWaits.next();
                            updateWaitsForLock = lockWaits.getInt(1) > 0;
                        }
                        Thread.sleep(20);
                    }
                    assertThat(updateWaitsForLock).isTrue();
                    otherRequest.commit();
                    update.get(10, TimeUnit.SECONDS);

                    // then
                    assertThat(postRepository.findById(post.getId()))
                            .get()
                            .extracting(Post::getContent)
                            .isEqualTo("수정 후 본문");
                } finally {
                    executor.shutdownNow();
                }
            }
        }
    }
}

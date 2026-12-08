package com.fmi.domain.post.post.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.enums.*;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.domain.user.user.repository.UserRepository;
import com.fmi.global.enums.SortType;
import com.fmi.support.IntegrationTestSupport;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
@DisplayName("PostSearchRepositoryCustomImpl")
class PostSearchRepositoryCustomImplTest extends IntegrationTestSupport {
    @Autowired
    private PostSearchRepositoryCustomImpl repository;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Nested
    @DisplayName("게시글 목록을 조회할 때")
    class DescribeAddressFilter {
        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"은평", "서울특별시 은평구", "서울특별시 은평구 연서로 1", "   ", "광진"})
        @DisplayName("주소 일부나 전체가 일치하거나 지역 제한이 없으면 다른 필터에 맞는 게시글만 반환한다")
        void itFiltersByAddressAndOtherConditions(String address) {
            // given
            User author = userRepository.save(User.builder()
                    .profile_img("")
                    .nickname("주소검색작성자")
                    .email("address@test.com")
                    .password("password")
                    .role(Role.USER)
                    .build());
            Post expected = postRepository.save(Post.create(
                    "지갑",
                    "서울특별시 은평구 연서로 1",
                    37.6,
                    126.9,
                    PostType.LOST,
                    Category.WALLET,
                    "지갑 분실",
                    false,
                    LocalDateTime.of(2026, 9, 10, 10, 0),
                    Radius.DISTANCE_1000,
                    author));
            postRepository.save(Post.create(
                    "가방",
                    "서울특별시 은평구 연서로 2",
                    37.6,
                    126.9,
                    PostType.LOST,
                    Category.BAG,
                    "가방 분실",
                    false,
                    LocalDateTime.of(2026, 9, 10, 10, 0),
                    Radius.DISTANCE_1000,
                    author));
            postRepository.save(Post.create(
                    "지갑",
                    "서울특별시 은평구 연서로 3",
                    37.6,
                    126.9,
                    PostType.FOUND,
                    Category.WALLET,
                    "지갑 습득",
                    false,
                    LocalDateTime.of(2026, 9, 10, 10, 0),
                    Radius.DISTANCE_1000,
                    author));
            Post otherRegion = postRepository.save(Post.create(
                    "지갑",
                    "서울특별시 성동구 성수이로 1",
                    37.54,
                    127.05,
                    PostType.LOST,
                    Category.WALLET,
                    "지갑 분실",
                    false,
                    LocalDateTime.of(2026, 9, 10, 10, 0),
                    Radius.DISTANCE_1000,
                    author));
            postRepository.flush();
            // when
            var result = repository.searchPostsByFiltersAndSort(
                    PostType.LOST,
                    PostStatus.SEARCHING,
                    Category.WALLET,
                    address,
                    SortType.LATEST,
                    null,
                    10,
                    null,
                    Set.of());
            // then
            Set<Long> expectedIds = Set.of(expected.getId());
            if (address == null || address.isBlank()) {
                expectedIds = Set.of(expected.getId(), otherRegion.getId());
            } else if (address.equals("광진")) {
                expectedIds = Set.of();
            }
            assertThat(result.postList())
                    .extracting(item -> item.id())
                    .containsExactlyInAnyOrderElementsOf(expectedIds);
            assertThat(result.postCount()).isEqualTo((long) expectedIds.size());
        }
    }

    @Nested
    @DisplayName("게시글 목록의 즐겨찾기 수를 반환할 때")
    class DescribeFavoriteCount {
        @Test
        @DisplayName("게시글의 즐겨찾기 수 컬럼 값을 반환한다")
        void itReturnsFavoriteCountColumn() {
            // given
            User author = userRepository.save(User.builder()
                    .profile_img("")
                    .nickname("즐겨찾기수작성자")
                    .email("favorite-count@test.com")
                    .password("password")
                    .role(Role.USER)
                    .build());
            Post post = postRepository.saveAndFlush(Post.create(
                    "지갑",
                    "즐겨찾기시 카운터구 1",
                    37.6,
                    126.9,
                    PostType.LOST,
                    Category.WALLET,
                    "지갑 분실",
                    false,
                    LocalDateTime.of(2026, 9, 10, 10, 0),
                    Radius.DISTANCE_1000,
                    author));
            jdbcTemplate.update("UPDATE post SET favorite_count = 3 WHERE id = ?", post.getId());
            entityManager.clear();

            // when
            var result = repository.searchPostsByFiltersAndSort(
                    null, null, null, "즐겨찾기시 카운터구", SortType.LATEST, null, 10, null, Set.of());

            // then
            assertThat(result.postList()).singleElement().satisfies(item -> assertThat(item.favoriteCount())
                    .isEqualTo(3L));
        }
    }
}

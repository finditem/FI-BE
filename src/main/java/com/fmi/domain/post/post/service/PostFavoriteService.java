package com.fmi.domain.post.post.service;

import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.PostFavorite;
import com.fmi.domain.post.post.data.enums.Category;
import com.fmi.domain.post.post.data.enums.PostType;
import com.fmi.domain.post.post.repository.PostFavoriteRepository;
import com.fmi.domain.post.post.repository.PostRepository;
import com.fmi.domain.post.post.web.dto.response.PostFavoriteResponse;
import com.fmi.domain.post.post.web.dto.response.PostPageResponse;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.service.UserQueryService;
import com.fmi.global.apiPayload.code.status.ErrorStatus;
import com.fmi.global.apiPayload.exception.GeneralException;
import com.fmi.global.enums.SortType;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PostFavoriteService {
    private final PostFavoriteRepository favoriteRepository;
    private final UserQueryService userQueryService;
    private final PostRepository postRepository;

    @Transactional(readOnly = true)
    public PostPageResponse getFavoritePost(
            UserDetails userDetails,
            PostType postType,
            Category category,
            String address,
            String keyword,
            SortType sortType,
            Long cursor,
            int size) {
        User user = userQueryService.findUser(userDetails.getUsername());

        return favoriteRepository.searchMyFavorites(
                user.getId(), postType, category, address, keyword, sortType, cursor, size);
    }

    @Transactional
    public PostFavoriteResponse addFavorite(Long postId, UserDetails userDetails) {
        User user = userQueryService.findUser(userDetails.getUsername());
        // 같은 게시글의 즐겨찾기 요청을 게시글 행 잠금으로 차례로 처리해 즐겨찾기 수가 중복으로 늘지 않게 한다.
        Post post = postRepository
                .findActiveByIdForUpdate(postId)
                .orElseThrow(() -> new GeneralException(ErrorStatus._POST_NOT_FOUND));
        PostFavorite postFavorite =
                favoriteRepository.findByUserAndPostForUpdate(user, post).orElse(null);

        if (Objects.isNull(postFavorite)) {
            favoriteRepository.save(PostFavorite.create(user, post));
            postRepository.increaseFavoriteCount(post.getId());
        } else if (!postFavorite.isFavorite()) {
            postFavorite.activate();
            postRepository.increaseFavoriteCount(post.getId());
        }

        return new PostFavoriteResponse(post.getId(), true);
    }

    @Transactional
    public PostFavoriteResponse deleteFavorite(Long postId, UserDetails userDetails) {
        User user = userQueryService.findUser(userDetails.getUsername());
        Post post = postRepository
                .findActiveByIdForUpdate(postId)
                .orElseThrow(() -> new GeneralException(ErrorStatus._POST_NOT_FOUND));

        PostFavorite postFavorite = favoriteRepository
                .findByUserAndPostForUpdate(user, post)
                .orElseThrow(() -> new GeneralException(ErrorStatus._POST_FAVORITE_NOT_FOUND));

        if (postFavorite.isFavorite()) {
            postFavorite.deactivate();
            postRepository.decreaseFavoriteCount(post.getId());
        }

        return new PostFavoriteResponse(post.getId(), false);
    }

    @Transactional(readOnly = true)
    public Long countByPostAndIsFavoriteTrue(Post post) {
        return favoriteRepository.countByPostAndIsFavoriteTrue(post);
    }

    @Transactional(readOnly = true)
    public boolean isFavoritePostByUser(User user, Post post) {
        return favoriteRepository
                .findByUserAndPost(user, post)
                .map(PostFavorite::isFavorite)
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public Map<Long, Boolean> getIsFavoriteMap(User user, List<Post> posts) {
        if (posts.isEmpty() || Objects.isNull(user)) return Collections.emptyMap();

        List<Long> postIdList = posts.stream().map(Post::getId).toList();

        Set<Long> favoritePostIdSet =
                new HashSet<>(favoriteRepository.findFavoritePostIdsByUserAndPostIds(user, postIdList));

        return postIdList.stream().collect(Collectors.toMap(id -> id, favoritePostIdSet::contains));
    }

    @Transactional(readOnly = true)
    public Map<Long, Long> getFavoriteCountMap(List<Post> posts) {
        if (posts.isEmpty()) return Collections.emptyMap();

        return favoriteRepository.countFavoritesByPosts(posts).stream()
                .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));
    }
}

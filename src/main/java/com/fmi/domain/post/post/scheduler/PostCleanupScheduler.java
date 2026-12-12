package com.fmi.domain.post.post.scheduler;

import com.fmi.domain.chat.room.data.ChatRoom;
import com.fmi.domain.chat.room.repository.ChatRoomRepository;
import com.fmi.domain.post.comment.data.CommentImage;
import com.fmi.domain.post.comment.repository.CommentImageRepository;
import com.fmi.domain.post.comment.repository.CommentLikeRepository;
import com.fmi.domain.post.comment.repository.CommentRepository;
import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.PostImage;
import com.fmi.domain.post.post.data.enums.ImageType;
import com.fmi.domain.post.post.repository.PostFavoriteRepository;
import com.fmi.domain.post.post.repository.PostImageRepository;
import com.fmi.domain.post.post.repository.PostRepository;
import com.fmi.domain.post.post.repository.PostTranslationRepository;
import com.fmi.domain.post.post.service.PostImageService;
import com.fmi.external.storage.S3Service;
import jakarta.transaction.Transactional;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class PostCleanupScheduler {
    private final PostRepository postRepository;
    private final PostImageRepository postImageRepository;
    private final PostFavoriteRepository postFavoriteRepository;
    private final CommentImageRepository commentImageRepository;
    private final CommentLikeRepository commentLikeRepository;
    private final CommentRepository commentRepository;
    private final PostTranslationRepository postTranslationRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final PostImageService postImageService;
    private final S3Service s3Service;

    @Scheduled(cron = "0 0 3 * * *")
    @Transactional
    public void cleanupDeletedPosts() {
        LocalDateTime threshold = LocalDateTime.now().minusDays(30);

        List<Post> expiredPosts = postRepository.findExpiredDeletedPosts(threshold);

        if (expiredPosts.isEmpty()) {
            log.info("삭제 만료된 게시글이 없습니다.");
            return;
        }

        List<Long> postIdList = expiredPosts.stream().map(Post::getId).toList();

        List<PostImage> postImageList = postImageRepository.findAllByPostIds(postIdList);

        List<String> imageUrlList = postImageList.stream()
                .filter(postImage -> Objects.equals(postImage.getImageType(), ImageType.NORMAL))
                .map(PostImage::getImgUrl)
                .filter(url -> Objects.nonNull(url) && !url.isBlank())
                .toList();

        List<CommentImage> commentImages = commentImageRepository.findAllByPostIds(postIdList);
        List<String> commentImageUrls = commentImages.stream()
                .map(CommentImage::getImgUrl)
                .filter(url -> url != null && !url.isBlank())
                .toList();

        List<String> allImageUrls = new ArrayList<>();
        allImageUrls.addAll(imageUrlList);
        allImageUrls.addAll(commentImageUrls);

        s3Service.delete(allImageUrls);

        commentImageRepository.deleteAllByPostIds(postIdList);
        commentLikeRepository.deleteAllByPostIds(postIdList);
        commentRepository.clearParentByPostIds(postIdList);
        commentRepository.deleteAllByPostIds(postIdList);
        postTranslationRepository.deleteAllByPostIds(postIdList);
        detachChatRooms(postIdList);

        postImageRepository.deleteAllByPostIds(postIdList);
        postFavoriteRepository.deleteAllByPostIds(postIdList);
        postRepository.deleteAllInBatch(expiredPosts);

        log.info("삭제 만료 게시글 정리 완료, postCount={}", postIdList.size());
    }

    private void detachChatRooms(List<Long> postIdList) {
        Map<Long, String> thumbnailUrls = postImageService.findThumbnailUrlMap(postIdList);

        for (ChatRoom room : chatRoomRepository.findAllByPostIds(postIdList)) {
            // 탈퇴로 삭제한 게시글은 복사된 정보가 없다. 이미 복사한 방은 썸네일을 덮지 않는다.
            if (!room.isSourcePostDeleted()) {
                Post post = room.getPost();
                room.snapshotFromPost(post, thumbnailUrls.get(post.getId()));
            }
            room.clearPostReference();
        }

        // 게시글 일괄 삭제보다 참조 해제가 먼저 DB에 반영되어야 한다.
        chatRoomRepository.flush();
    }
}

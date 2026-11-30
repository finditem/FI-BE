package com.fmi.domain.post.post.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fmi.domain.post.post.data.Post;
import com.fmi.domain.post.post.data.PostImage;
import com.fmi.domain.post.post.data.enums.Category;
import com.fmi.domain.post.post.data.enums.ImageType;
import com.fmi.domain.post.post.data.enums.PostType;
import com.fmi.domain.post.post.data.enums.Radius;
import com.fmi.domain.post.post.repository.PostImageRepository;
import com.fmi.domain.post.post.repository.PostRepository;
import com.fmi.domain.post.post.web.dto.request.PostUpdateRequest;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.domain.user.user.repository.UserRepository;
import com.fmi.external.storage.S3Service;
import com.fmi.global.apiPayload.code.status.ErrorStatus;
import com.fmi.global.apiPayload.exception.GeneralException;
import com.fmi.global.dto.UploadedImage;
import com.fmi.support.IntegrationTestSupport;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.userdetails.UserDetails;
import software.amazon.awssdk.services.s3.S3Client;

@DisplayName("PostService")
class PostServiceUpdateTest extends IntegrationTestSupport {

    private static final String BUCKET_PATH = "/test-bucket/";

    @Autowired
    private PostService postService;

    @Autowired
    private PostRepository postRepository;

    @Autowired
    private PostImageRepository postImageRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private S3Service s3Service;

    @Autowired
    private S3Client s3Client;

    @Nested
    @DisplayName("게시글 이미지를 수정할 때")
    class DescribeUpdateImages {

        @Nested
        @DisplayName("기존 이미지를 지운 뒤 존재하지 않는 대표 이미지를 지정해 롤백되면")
        class ContextWhenRolledBack {

            @Test
            @DisplayName("기존 이미지 행과 S3 파일을 그대로 유지한다")
            void itKeepsExistingImageRowsAndFiles() {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .email("rollback-author@test.com")
                        .nickname("롤백작성자")
                        .password("test-password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "롤백 지갑",
                        "서울",
                        37.54,
                        127.05,
                        PostType.LOST,
                        Category.WALLET,
                        "수정 롤백 검증",
                        false,
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                UploadedImage uploaded = s3Service
                        .uploadWithThumbnail(List.of(new MockMultipartFile("image", "old.png", "image/png", PNG_IMAGE)))
                        .get(0);
                postImageRepository.save(
                        PostImage.create(uploaded.originalUrl(), uploaded.thumbnailUrl(), ImageType.THUMBNAIL, post));
                UserDetails principal = org.springframework.security.core.userdetails.User.withUsername(
                                author.getEmail())
                        .password("test-password")
                        .roles("USER")
                        .build();
                PostUpdateRequest request = new PostUpdateRequest(
                        null, null, null, null, null, null, null, null, null, null, List.of(), Long.MAX_VALUE);

                // when & then
                assertThatThrownBy(() -> postService.updatePost(post.getId(), request, principal, null))
                        .isInstanceOf(GeneralException.class)
                        .extracting(exception -> ((GeneralException) exception).getCode())
                        .isEqualTo(ErrorStatus._POST_IMAGE_NOT_FOUND);
                assertThat(postImageRepository.findByPost(post)).hasSize(1);
                String originalKey = uploaded.originalUrl()
                        .substring(uploaded.originalUrl().indexOf(BUCKET_PATH) + BUCKET_PATH.length());
                String thumbnailKey = uploaded.thumbnailUrl()
                        .substring(uploaded.thumbnailUrl().indexOf(BUCKET_PATH) + BUCKET_PATH.length());
                assertThat(s3Client.listObjectsV2(listRequest ->
                                        listRequest.bucket("test-bucket").prefix(originalKey))
                                .contents())
                        .hasSize(1);
                assertThat(s3Client.listObjectsV2(listRequest ->
                                        listRequest.bucket("test-bucket").prefix(thumbnailKey))
                                .contents())
                        .hasSize(1);
            }
        }

        @Nested
        @DisplayName("기존 이미지를 지우고 새 이미지로 바꿔 커밋되면")
        class ContextWhenCommitted {

            @Test
            @DisplayName("기존 이미지 행과 S3 파일을 지우고 새 이미지를 저장한다")
            void itReplacesExistingImageRowsAndFiles() {
                // given
                User author = userRepository.save(User.builder()
                        .profile_img("")
                        .email("replace-author@test.com")
                        .nickname("교체작성자")
                        .password("test-password")
                        .role(Role.USER)
                        .build());
                Post post = postRepository.save(Post.create(
                        "교체 지갑",
                        "서울",
                        37.54,
                        127.05,
                        PostType.LOST,
                        Category.WALLET,
                        "수정 교체 검증",
                        false,
                        LocalDateTime.of(2026, 9, 10, 10, 0),
                        Radius.DISTANCE_1000,
                        author));
                UploadedImage uploaded = s3Service
                        .uploadWithThumbnail(List.of(new MockMultipartFile("image", "old.png", "image/png", PNG_IMAGE)))
                        .get(0);
                postImageRepository.save(
                        PostImage.create(uploaded.originalUrl(), uploaded.thumbnailUrl(), ImageType.THUMBNAIL, post));
                UserDetails principal = org.springframework.security.core.userdetails.User.withUsername(
                                author.getEmail())
                        .password("test-password")
                        .roles("USER")
                        .build();
                PostUpdateRequest request = new PostUpdateRequest(
                        null, null, null, null, null, null, null, null, null, null, List.of(), null);

                // when
                postService.updatePost(
                        post.getId(),
                        request,
                        principal,
                        List.of(new MockMultipartFile("image", "new.png", "image/png", PNG_IMAGE)));

                // then
                List<PostImage> images = postImageRepository.findByPost(post);
                assertThat(images).hasSize(1);
                assertThat(images.get(0).getImgUrl()).isNotEqualTo(uploaded.originalUrl());
                String originalKey = uploaded.originalUrl()
                        .substring(uploaded.originalUrl().indexOf(BUCKET_PATH) + BUCKET_PATH.length());
                String thumbnailKey = uploaded.thumbnailUrl()
                        .substring(uploaded.thumbnailUrl().indexOf(BUCKET_PATH) + BUCKET_PATH.length());
                assertThat(s3Client.listObjectsV2(listRequest ->
                                        listRequest.bucket("test-bucket").prefix(originalKey))
                                .contents())
                        .isEmpty();
                assertThat(s3Client.listObjectsV2(listRequest ->
                                        listRequest.bucket("test-bucket").prefix(thumbnailKey))
                                .contents())
                        .isEmpty();
            }
        }
    }
}

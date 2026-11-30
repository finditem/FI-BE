package com.fmi.external.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fmi.global.apiPayload.code.status.ErrorStatus;
import com.fmi.global.apiPayload.exception.GeneralException;
import com.fmi.global.dto.UploadedImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

@Testcontainers
@DisplayName("S3Service")
class S3ServiceTest {

    private static final String BUCKET = "test-bucket";
    private static final String GPS_TEXT = "GPS 37.5665N 126.9780E";

    @Container
    private static final GenericContainer<?> S3_MOCK = new GenericContainer<>("adobe/s3mock:3.12.0")
            .withEnv("initialBuckets", BUCKET)
            .withExposedPorts(9090)
            .waitingFor(Wait.forLogMessage(".*Started S3MockApplication.*", 1));

    private S3Client s3Client;
    private S3Service s3Service;
    private byte[] jpegWithGps;
    private byte[] plainPng;

    @BeforeEach
    void setUp() throws Exception {
        s3Client = S3Client.builder()
                .endpointOverride(URI.create("http://" + S3_MOCK.getHost() + ":" + S3_MOCK.getMappedPort(9090)))
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(
                        StaticCredentialsProvider.create(AwsBasicCredentials.create("test-key", "test-secret")))
                .forcePathStyle(true)
                .build();
        s3Service = new S3Service(s3Client);
        ReflectionTestUtils.setField(s3Service, "bucketName", BUCKET);

        BufferedImage image = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream jpegOutput = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", jpegOutput);
        byte[] plainJpeg = jpegOutput.toByteArray();
        byte[] exifPayload = ("Exif\0\0" + GPS_TEXT).getBytes(StandardCharsets.US_ASCII);
        jpegWithGps = ByteBuffer.allocate(plainJpeg.length + exifPayload.length + 4)
                .put(plainJpeg, 0, 2)
                .put(new byte[] {(byte) 0xFF, (byte) 0xE1, 0x00, (byte) (exifPayload.length + 2)})
                .put(exifPayload)
                .put(plainJpeg, 2, plainJpeg.length - 2)
                .array();

        ByteArrayOutputStream pngOutput = new ByteArrayOutputStream();
        ImageIO.write(image, "png", pngOutput);
        plainPng = pngOutput.toByteArray();
    }

    @Nested
    @DisplayName("이미지를 업로드할 때")
    class DescribeUpload {

        @Nested
        @DisplayName("GPS 정보가 담긴 JPEG이면")
        class ContextWithGpsJpeg {

            @Test
            @DisplayName("메타데이터를 제거하고 image/jpeg로 저장한다")
            void itStoresJpegWithoutMetadata() {
                // given
                MockMultipartFile file = new MockMultipartFile("image", "home-photo.jpg", "image/jpeg", jpegWithGps);

                // when
                String url = s3Service.upload(List.of(file)).get(0);

                // then
                String key = url.substring(url.indexOf("/" + BUCKET + "/") + BUCKET.length() + 2);
                ResponseBytes<GetObjectResponse> stored = s3Client.getObjectAsBytes(
                        request -> request.bucket(BUCKET).key(key));
                assertThat(stored.asString(StandardCharsets.ISO_8859_1)).doesNotContain(GPS_TEXT);
                assertThat(stored.response().contentType()).isEqualTo("image/jpeg");
                assertThat(key).matches("[0-9a-f-]{36}\\.jpg");
            }
        }

        @Nested
        @DisplayName("확장자와 실제 형식이 다르면")
        class ContextWithMismatchedExtension {

            @Test
            @DisplayName("파일 내용의 형식으로 key 확장자와 Content-Type을 정한다")
            void itUsesDetectedFormat() {
                // given
                MockMultipartFile file = new MockMultipartFile("image", "screenshot.JPG", "image/jpeg", plainPng);

                // when
                String url = s3Service.upload(List.of(file)).get(0);

                // then
                String key = url.substring(url.indexOf("/" + BUCKET + "/") + BUCKET.length() + 2);
                String contentType = s3Client.headObject(
                                request -> request.bucket(BUCKET).key(key))
                        .contentType();
                assertThat(key).endsWith(".png");
                assertThat(contentType).isEqualTo("image/png");
            }
        }

        @Nested
        @DisplayName("허용된 확장자지만 이미지가 아니면")
        class ContextWithNonImageContent {

            @Test
            @DisplayName("FILE415-EXT_UNSUPPORTED로 거절하고 저장하지 않는다")
            void itRejectsWithoutStoring() {
                // given
                MockMultipartFile file = new MockMultipartFile(
                        "image", "fake.jpg", "image/jpeg", "<html>not image</html>".getBytes(StandardCharsets.UTF_8));
                int objectCountBefore = s3Client.listObjectsV2(request -> request.bucket(BUCKET))
                        .contents()
                        .size();

                // when & then
                assertThatThrownBy(() -> s3Service.upload(List.of(file)))
                        .isInstanceOf(GeneralException.class)
                        .extracting(exception -> ((GeneralException) exception).getCode())
                        .isEqualTo(ErrorStatus._INVALID_FILE_EXTENSION);
                int objectCountAfter = s3Client.listObjectsV2(request -> request.bucket(BUCKET))
                        .contents()
                        .size();
                assertThat(objectCountAfter).isEqualTo(objectCountBefore);
            }
        }

        @Nested
        @DisplayName("JPEG 시그니처지만 구조가 깨져 있으면")
        class ContextWithBrokenJpeg {

            @Test
            @DisplayName("FILE415-EXT_UNSUPPORTED로 거절한다")
            void itRejectsBrokenJpeg() {
                // given
                byte[] brokenJpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x7F, (byte) 0xFF, 'J', 'F'};
                MockMultipartFile file = new MockMultipartFile("image", "broken.jpg", "image/jpeg", brokenJpeg);

                // when & then
                assertThatThrownBy(() -> s3Service.upload(List.of(file)))
                        .isInstanceOf(GeneralException.class)
                        .extracting(exception -> ((GeneralException) exception).getCode())
                        .isEqualTo(ErrorStatus._INVALID_FILE_EXTENSION);
            }
        }
    }

    @Nested
    @DisplayName("원본과 썸네일을 함께 업로드할 때")
    class DescribeUploadWithThumbnail {

        @Test
        @DisplayName("원본 파일명 없이 표준 Content-Type으로 원본과 썸네일을 저장한다")
        void itStoresOriginalAndThumbnail() {
            // given
            MockMultipartFile file = new MockMultipartFile("image", "home-photo.jpeg", "image/jpeg", jpegWithGps);

            // when
            UploadedImage uploaded =
                    s3Service.uploadWithThumbnail(List.of(file)).get(0);

            // then
            String originalUrl = uploaded.originalUrl();
            String thumbnailUrl = uploaded.thumbnailUrl();
            String originalKey = originalUrl.substring(originalUrl.indexOf("/" + BUCKET + "/") + BUCKET.length() + 2);
            String thumbnailKey =
                    thumbnailUrl.substring(thumbnailUrl.indexOf("/" + BUCKET + "/") + BUCKET.length() + 2);
            assertThat(originalKey).matches("[0-9a-f-]{36}\\.jpg");
            assertThat(thumbnailKey).matches("thumb_[0-9a-f-]{36}\\.jpg");
            assertThat(s3Client.headObject(request -> request.bucket(BUCKET).key(thumbnailKey))
                            .contentType())
                    .isEqualTo("image/jpeg");
        }
    }

    @Nested
    @DisplayName("이미지를 삭제할 때")
    class DescribeDelete {

        @Nested
        @DisplayName("트랜잭션 안에서 호출하고")
        class ContextInTransaction {

            @Test
            @DisplayName("커밋되면 커밋 전에는 남겨 두고 커밋 뒤에 삭제한다")
            void itDeletesAfterCommit() {
                // given
                MockMultipartFile file = new MockMultipartFile("image", "photo.png", "image/png", plainPng);
                String uploadedUrl = s3Service.upload(List.of(file)).get(0);
                String key = uploadedUrl.substring(uploadedUrl.indexOf("/" + BUCKET + "/") + BUCKET.length() + 2);
                String url = "https://" + BUCKET + ".s3.ap-northeast-2.amazonaws.com/" + key;
                TransactionSynchronizationManager.initSynchronization();

                try {
                    // when
                    s3Service.delete(List.of(url));

                    // then
                    assertThat(s3Client.listObjectsV2(
                                            request -> request.bucket(BUCKET).prefix(key))
                                    .contents())
                            .hasSize(1);
                    TransactionSynchronizationManager.getSynchronizations()
                            .forEach(TransactionSynchronization::afterCommit);
                    assertThat(s3Client.listObjectsV2(
                                            request -> request.bucket(BUCKET).prefix(key))
                                    .contents())
                            .isEmpty();
                } finally {
                    TransactionSynchronizationManager.clearSynchronization();
                }
            }

            @Test
            @DisplayName("롤백되면 삭제하지 않는다")
            void itKeepsObjectOnRollback() {
                // given
                MockMultipartFile file = new MockMultipartFile("image", "photo.png", "image/png", plainPng);
                String uploadedUrl = s3Service.upload(List.of(file)).get(0);
                String key = uploadedUrl.substring(uploadedUrl.indexOf("/" + BUCKET + "/") + BUCKET.length() + 2);
                String url = "https://" + BUCKET + ".s3.ap-northeast-2.amazonaws.com/" + key;
                TransactionSynchronizationManager.initSynchronization();

                try {
                    // when
                    s3Service.delete(List.of(url));
                    TransactionSynchronizationManager.getSynchronizations()
                            .forEach(synchronization ->
                                    synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

                    // then
                    assertThat(s3Client.listObjectsV2(
                                            request -> request.bucket(BUCKET).prefix(key))
                                    .contents())
                            .hasSize(1);
                } finally {
                    TransactionSynchronizationManager.clearSynchronization();
                }
            }

            @Test
            @DisplayName("커밋 뒤 S3 삭제가 실패해도 예외를 전파하지 않는다")
            void itDoesNotPropagateFailureAfterCommit() {
                // given
                MockMultipartFile file = new MockMultipartFile("image", "photo.png", "image/png", plainPng);
                String uploadedUrl = s3Service.upload(List.of(file)).get(0);
                String key = uploadedUrl.substring(uploadedUrl.indexOf("/" + BUCKET + "/") + BUCKET.length() + 2);
                String url = "https://" + BUCKET + ".s3.ap-northeast-2.amazonaws.com/" + key;
                ReflectionTestUtils.setField(s3Service, "bucketName", "missing-bucket");
                TransactionSynchronizationManager.initSynchronization();

                try {
                    s3Service.delete(List.of(url));

                    // when & then
                    assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations()
                                    .forEach(TransactionSynchronization::afterCommit))
                            .doesNotThrowAnyException();
                } finally {
                    TransactionSynchronizationManager.clearSynchronization();
                }
            }

            @Test
            @DisplayName("URL 형식이 잘못되어도 예외를 전파하지 않는다")
            void itDoesNotPropagateInvalidUrlError() {
                // given
                TransactionSynchronizationManager.initSynchronization();

                try {
                    // when & then
                    assertThatCode(() -> {
                                s3Service.delete(List.of("invalid url"));
                                TransactionSynchronizationManager.getSynchronizations()
                                        .forEach(TransactionSynchronization::afterCommit);
                            })
                            .doesNotThrowAnyException();
                } finally {
                    TransactionSynchronizationManager.clearSynchronization();
                }
            }
        }

        @Nested
        @DisplayName("트랜잭션 밖에서 호출하면")
        class ContextWithoutTransaction {

            @Test
            @DisplayName("바로 삭제한다")
            void itDeletesImmediately() {
                // given
                MockMultipartFile file = new MockMultipartFile("image", "photo.png", "image/png", plainPng);
                String uploadedUrl = s3Service.upload(List.of(file)).get(0);
                String key = uploadedUrl.substring(uploadedUrl.indexOf("/" + BUCKET + "/") + BUCKET.length() + 2);
                String url = "https://" + BUCKET + ".s3.ap-northeast-2.amazonaws.com/" + key;

                // when
                s3Service.delete(List.of(url));

                // then
                assertThat(s3Client.listObjectsV2(
                                        request -> request.bucket(BUCKET).prefix(key))
                                .contents())
                        .isEmpty();
            }

            @Test
            @DisplayName("S3 삭제가 실패하면 FILE500-DELETE_IO를 던진다")
            void itThrowsWhenS3DeleteFails() {
                // given
                MockMultipartFile file = new MockMultipartFile("image", "photo.png", "image/png", plainPng);
                String uploadedUrl = s3Service.upload(List.of(file)).get(0);
                String key = uploadedUrl.substring(uploadedUrl.indexOf("/" + BUCKET + "/") + BUCKET.length() + 2);
                String url = "https://" + BUCKET + ".s3.ap-northeast-2.amazonaws.com/" + key;
                ReflectionTestUtils.setField(s3Service, "bucketName", "missing-bucket");

                // when & then
                assertThatThrownBy(() -> s3Service.delete(List.of(url)))
                        .isInstanceOf(GeneralException.class)
                        .extracting(exception -> ((GeneralException) exception).getCode())
                        .isEqualTo(ErrorStatus._IO_EXCEPTION_DELETE_FILE);
            }

            @Test
            @DisplayName("URL 형식이 잘못되면 FILE400-URL_INVALID를 던진다")
            void itThrowsWhenUrlIsInvalid() {
                // when & then
                assertThatThrownBy(() -> s3Service.delete(List.of("invalid url")))
                        .isInstanceOf(GeneralException.class)
                        .extracting(exception -> ((GeneralException) exception).getCode())
                        .isEqualTo(ErrorStatus._INVALID_URL_FORMAT);
            }
        }
    }

    @Nested
    @SpringJUnitConfig(S3ServiceBeanConfig.class)
    @DisplayName("스프링이 관리하는 S3Service로 삭제할 때")
    class DescribeDeleteAsSpringBean {

        @Autowired
        private S3Service beanS3Service;

        @Autowired
        private S3Client beanS3Client;

        @Test
        @DisplayName("트랜잭션 밖에서 S3 삭제가 실패하면 FILE500-DELETE_IO를 던진다")
        void itThrowsWhenS3DeleteFailsWithoutTransaction() {
            // given
            when(beanS3Client.deleteObjects(any(DeleteObjectsRequest.class))).thenThrow(new RuntimeException("S3 장애"));
            String url = "https://" + BUCKET + ".s3.ap-northeast-2.amazonaws.com/photo.png";

            // when & then
            assertThatThrownBy(() -> beanS3Service.delete(List.of(url)))
                    .isInstanceOf(GeneralException.class)
                    .extracting(exception -> ((GeneralException) exception).getCode())
                    .isEqualTo(ErrorStatus._IO_EXCEPTION_DELETE_FILE);
        }
    }

    @TestConfiguration
    @EnableTransactionManagement
    static class S3ServiceBeanConfig {

        @Bean
        S3Client s3Client() {
            return mock(S3Client.class);
        }

        @Bean
        S3Service s3Service(S3Client s3Client) {
            return new S3Service(s3Client);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new AbstractPlatformTransactionManager() {
                @Override
                protected Object doGetTransaction() {
                    return new Object();
                }

                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {}

                @Override
                protected void doCommit(DefaultTransactionStatus status) {}

                @Override
                protected void doRollback(DefaultTransactionStatus status) {}
            };
        }
    }
}

package com.fmi.external.storage;

import com.fmi.global.apiPayload.code.status.ErrorStatus;
import com.fmi.global.apiPayload.exception.GeneralException;
import com.fmi.global.dto.UploadedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.coobird.thumbnailator.Thumbnails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Slf4j
@Service
@RequiredArgsConstructor
public class S3Service {
    private final S3Client s3Client;

    @Value("${spring.cloud.aws.s3.bucket}")
    private String bucketName;

    // 썸네일 최대 변 길이(px)
    private static final int THUMBNAIL_SIZE = 180;
    // 썸네일 JPEG 압축 품질 (0.0 ~ 1.0)
    private static final double THUMBNAIL_QUALITY = 0.8;

    // S3에 저장된 이미지 객체의 public url을 반환
    public List<String> upload(List<MultipartFile> files) {
        // 각 파일을 업로드하고 url을 리스트로 반환
        return files.stream().map(this::uploadImage).toList();
    }

    // 원본 + 목록용 썸네일을 함께 S3에 업로드하고 (원본 url, 썸네일 url) 쌍을 반환
    public List<UploadedImage> uploadWithThumbnail(List<MultipartFile> files) {
        return files.stream().map(this::uploadImageWithThumbnail).toList();
    }

    private UploadedImage uploadImageWithThumbnail(MultipartFile file) {
        validateFile(file.getOriginalFilename());
        byte[] image = readImage(file);
        ImageFormat format = detectImageFormat(image);
        String originalUrl = uploadImageToS3(image, format);
        String thumbnailUrl = uploadThumbnailToS3(image, format);
        return new UploadedImage(originalUrl, thumbnailUrl);
    }

    // 원본을 축소한 썸네일을 생성하여 S3에 업로드하고 public url을 반환
    private String uploadThumbnailToS3(byte[] image, ImageFormat format) {
        String s3FileName = "thumb_" + UUID.randomUUID() + "." + format.extension();

        try (InputStream inputStream = new ByteArrayInputStream(image);
                ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            Thumbnails.of(inputStream)
                    .size(THUMBNAIL_SIZE, THUMBNAIL_SIZE) // 비율 유지하며 최대 변이 THUMBNAIL_SIZE가 되도록 축소
                    .outputQuality(THUMBNAIL_QUALITY)
                    .outputFormat(format.extension())
                    .toOutputStream(outputStream);

            byte[] thumbnailBytes = outputStream.toByteArray();

            PutObjectRequest putObjectRequest = PutObjectRequest.builder()
                    .bucket(bucketName)
                    .key(s3FileName)
                    .contentType(format.contentType())
                    .contentLength((long) thumbnailBytes.length)
                    .build();
            s3Client.putObject(putObjectRequest, RequestBody.fromBytes(thumbnailBytes));
        } catch (Exception exception) {
            log.error(exception.getMessage(), exception);
            throw new GeneralException(ErrorStatus._IO_EXCEPTION_UPLOAD_FILE);
        }

        return s3Client.utilities()
                .getUrl(url -> url.bucket(bucketName).key(s3FileName))
                .toString();
    }

    // validateFile메서드를 호출하여 유효성 검증 후 uploadImageToS3메서드에 데이터를 반환하여 S3에 파일 업로드, public url을 받아 서비스 로직에 반환
    private String uploadImage(MultipartFile file) {
        validateFile(file.getOriginalFilename()); // 파일 유효성 검증
        byte[] image = readImage(file);
        ImageFormat format = detectImageFormat(image); // 파일 내용으로 이미지 형식 판별
        return uploadImageToS3(image, format); // 이미지를 S3에 업로드하고, 저장된 파일의 public url을 서비스 로직에 반환
    }

    private byte[] readImage(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException exception) {
            log.error(exception.getMessage(), exception);
            throw new GeneralException(ErrorStatus._IO_EXCEPTION_UPLOAD_FILE);
        }
    }

    // 확장자와 관계없이 파일 내용이 JPEG 또는 PNG가 아니면 허용되지 않는 형식으로 거절
    private ImageFormat detectImageFormat(byte[] image) {
        return ImageFormat.detect(image).orElseThrow(() -> new GeneralException(ErrorStatus._INVALID_FILE_EXTENSION));
    }

    // 파일 유효성 검증
    private void validateFile(String filename) {
        // 파일 존재 유무 검증
        if (filename == null || filename.isEmpty()) {
            throw new GeneralException(ErrorStatus._NOT_EXIST_FILE);
        }

        // 확장자 존재 유무 검증
        int lastDotIndex = filename.lastIndexOf(".");
        if (lastDotIndex == -1) {
            throw new GeneralException(ErrorStatus._NOT_EXIST_FILE_EXTENSION);
        }

        // 허용되지 않는 확장자 검증
        String fileExtension = filename.substring(filename.lastIndexOf(".") + 1).toLowerCase();
        List<String> allowedExtensions = Arrays.asList("jpg", "png", "jpeg");

        if (!allowedExtensions.contains(fileExtension)) {
            throw new GeneralException(ErrorStatus._INVALID_FILE_EXTENSION);
        }
    }

    // 직접적으로 S3에 업로드
    private String uploadImageToS3(byte[] image, ImageFormat format) {
        // 원본 파일명을 노출하지 않도록 UUID와 실제 형식의 확장자로 저장
        String s3FileName = UUID.randomUUID() + "." + format.extension();

        // 촬영 위치, 촬영 시각, 기기 정보 등 메타데이터를 제거한 이미지
        byte[] cleanedImage;
        try {
            cleanedImage = ImageMetadataRemover.remove(image, format);
        } catch (IllegalArgumentException exception) {
            log.warn("이미지 구조를 읽을 수 없습니다: {}", exception.getMessage());
            throw new GeneralException(ErrorStatus._INVALID_FILE_EXTENSION);
        }

        try {
            // PutObjectRequest 객체 생성
            PutObjectRequest putObjectRequest = PutObjectRequest.builder()
                    .bucket(bucketName) // 버킷 이름
                    .key(s3FileName) // 저장할 파일 이름
                    .contentType(format.contentType()) // 이미지 MIME 타입
                    .contentLength((long) cleanedImage.length) // 파일 크기
                    .build();
            // S3에 이미지 업로드
            s3Client.putObject(putObjectRequest, RequestBody.fromBytes(cleanedImage));
        } catch (Exception exception) {
            log.error(exception.getMessage(), exception);
            throw new GeneralException(ErrorStatus._IO_EXCEPTION_UPLOAD_FILE);
        }

        // public url 반환
        return s3Client.utilities()
                .getUrl(url -> url.bucket(bucketName).key(s3FileName))
                .toString();
    }

    // 이미지의 public url을 이용하여 S3에서 해당 이미지를 제거, getKeyFromImageAddress 메서드를 호출하여 삭제에 필요한 key 획득
    // 트랜잭션 안에서 호출하면 커밋 뒤에 삭제한다. 롤백되면 삭제하지 않아 DB에 남은 이미지 URL이 깨지지 않는다.
    public void delete(List<String> imageUrls) {
        if (imageUrls == null || imageUrls.isEmpty()) {
            return;
        }

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteAfterCommit(imageUrls);
                }
            });
            return;
        }

        deleteObjects(imageUrls.stream().map(this::getKeyFromImageUrls).toList());
    }

    // 이미 커밋된 요청은 실패시키지 않고, 삭제하지 못한 파일은 로그로 남긴다. URL 형식 오류도 같다.
    private void deleteAfterCommit(List<String> imageUrls) {
        try {
            deleteObjects(imageUrls.stream().map(this::getKeyFromImageUrls).toList());
        } catch (Exception exception) {
            log.warn("커밋 뒤 S3 이미지 삭제에 실패했습니다. urls={}", imageUrls, exception);
        }
    }

    private void deleteObjects(List<String> keys) {
        try {
            // S3에서 파일을 삭제하기 위한 요청 객체 생성
            DeleteObjectsRequest deleteObjectsRequest = DeleteObjectsRequest.builder()
                    .bucket(bucketName) // S3 버킷 이름 지정
                    .delete(delete -> delete.objects(
                            // S3 객체들을 삭제할 객체 목록을 생성
                            keys.stream()
                                    .map(key ->
                                            ObjectIdentifier.builder().key(key).build())
                                    .toList()))
                    .build();
            s3Client.deleteObjects(deleteObjectsRequest); // S3에서 객체 삭제
        } catch (Exception exception) {
            log.error(exception.getMessage(), exception);
            throw new GeneralException(ErrorStatus._IO_EXCEPTION_DELETE_FILE);
        }
    }

    // S3 URL 형식인지 검증
    public boolean isValidS3Url(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        return url.startsWith("https://") && url.contains(".s3.");
    }

    // 삭제에 필요한 key 반환
    private String getKeyFromImageUrls(String imageUrl) {
        try {
            URL url = new URI(imageUrl).toURL(); // 인코딩된 주소를 URI 객체로 변환 후 URL 객체로 변환
            String decodedKey =
                    URLDecoder.decode(url.getPath(), StandardCharsets.UTF_8); // URI에서 경로 부분을 가져와 URL 디코딩을 통해 실제 키로 변환
            String key = decodedKey.substring(1); // 경로 앞에 '/'가 있으므로 이를 제거
            // 경로 방식 URL(host/bucket/key)이면 버킷 이름도 제거
            String bucketPrefix = bucketName + "/";
            return key.startsWith(bucketPrefix) ? key.substring(bucketPrefix.length()) : key;
        } catch (Exception exception) {
            log.error(exception.getMessage(), exception);
            throw new GeneralException(ErrorStatus._INVALID_URL_FORMAT);
        }
    }
}

package com.yeogong.demo.s3file.service;

import com.yeogong.demo.s3file.port.FileUploadUrlIssuer;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.time.Duration;

/**
 * {@link FileUploadUrlIssuer}의 S3 호환(Cloudflare R2) 구현 — 원래 {@code S3Service#providePresignUrl} 안에 있던
 * presign 호출만 떼어 왔다.
 */
@Component
@RequiredArgsConstructor
public class S3PresignedUrlIssuer implements FileUploadUrlIssuer {

    private static final Duration SIGNATURE_DURATION = Duration.ofMinutes(10);

    @Value("${spring.cloud.aws.s3.bucket}")
    private String bucket;

    private final S3Presigner s3Presigner;

    @Override
    public String issuePutUrl(String key, String contentType, long contentLength) {
        return presign(baseRequest(key, contentType, contentLength).build());
    }

    // checksumSHA256을 넣으면 presigner가 x-amz-checksum-sha256을 서명 헤더로 포함한다 — R2가 PUT 시
    // 받은 바이트의 해시와 대조해 다르면 거부한다.
    @Override
    public String issuePutUrl(String key, String contentType, long contentLength, String checksumSha256) {
        return presign(baseRequest(key, contentType, contentLength)
                .checksumSHA256(checksumSha256)
                .build());
    }

    private PutObjectRequest.Builder baseRequest(String key, String contentType, long contentLength) {
        return PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(contentType)
                .contentLength(contentLength);
    }

    private String presign(PutObjectRequest putObjectRequest) {
        PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                .signatureDuration(SIGNATURE_DURATION)
                .putObjectRequest(putObjectRequest)
                .build();

        PresignedPutObjectRequest presigned = s3Presigner.presignPutObject(presignRequest);
        return presigned.url().toString();
    }
}

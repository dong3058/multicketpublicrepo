package com.yeogong.demo.s3file.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
@Schema(description = "S3 Presigned URL 발급 응답 (v2 — SHA-256 체크섬 포함)")
public class PresignResponseV2 {

    @Schema(description = "Presigned PUT URL (유효시간 10분). x-amz-checksum-sha256 헤더가 서명에 포함돼 있어, " +
            "PUT 시 Content-Type과 함께 checksumSha256 값을 그대로 x-amz-checksum-sha256 헤더로 보내야 한다.",
            example = "https://<accountid>.r2.cloudflarestorage.com/bucket/img/performance_poster/uuid.jpg?X-Amz-Algorithm=...")
    private String presignUrl;

    @Schema(description = "업로드 완료 후 사용할 CDN URL (create/update API의 imageUrl 필드에 전달)",
            example = "https://cdn.example.com/img/performance_poster/uuid.jpg")
    private String cdnUrl;

    @Schema(description = "요청에 보낸 SHA-256(Base64)을 그대로 돌려준다. PUT 요청의 x-amz-checksum-sha256 헤더 값으로 그대로 쓴다 — " +
            "이 값과 다른 내용을 올리면 스토리지가 업로드를 거부한다.",
            example = "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=")
    private String checksumSha256;
}

package com.yeogong.demo.s3file.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
@Schema(description = "S3 Presigned URL 발급 응답")
public class PresignResponse {

    @Schema(description = "S3 Presigned PUT URL (유효시간 10분, 이 URL로 파일을 직접 PUT 업로드)",
            example = "https://bucket.s3.ap-northeast-2.amazonaws.com/img/performance_poster/uuid.jpg?X-Amz-Algorithm=...")
    private String presignUrl;

    @Schema(description = "업로드 완료 후 사용할 CDN URL (create/update API의 imageUrl 필드에 전달)",
            example = "https://cdn.example.com/img/performance_poster/uuid.jpg")
    private String cdnUrl;
}

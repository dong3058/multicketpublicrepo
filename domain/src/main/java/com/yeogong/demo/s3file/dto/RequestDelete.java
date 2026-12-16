package com.yeogong.demo.s3file.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

@Getter
@Schema(description = "S3 파일 삭제 요청")
public class RequestDelete {

    @NotBlank
    @Schema(description = "삭제할 파일의 CDN URL",
            example = "https://cdn.example.com/img/performance_poster/uuid.jpg")
    private String cdnUrl;
}

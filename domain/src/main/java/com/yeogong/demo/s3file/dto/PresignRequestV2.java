package com.yeogong.demo.s3file.dto;

import com.yeogong.demo.s3file.domain.S3RefType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "S3 Presigned URL 발급 요청 (v2 — 파일 없이 체크섬·형식·크기만 보냄)")
public class PresignRequestV2 {

    // SHA-256 digest(32바이트)를 Base64로 인코딩하면 항상 44자이고 '=' 하나로 끝난다.
    @NotBlank
    @Pattern(regexp = "^[A-Za-z0-9+/]{43}=$", message = "SHA-256 digest를 Base64로 인코딩한 44자 값이어야 합니다")
    @Schema(description = "업로드할 파일 전체의 SHA-256 digest를 Base64로 인코딩한 값. PUT 시 x-amz-checksum-sha256 헤더로 그대로 보낸다.",
            example = "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=")
    private String checksumSha256;

    @NotBlank
    @Schema(description = "업로드할 파일의 MIME 타입 (image/jpeg, image/png, image/webp). PUT 시 Content-Type 헤더로 그대로 보낸다.",
            example = "image/png")
    private String fileType;

    @NotNull
    @Positive
    @Schema(description = "업로드할 파일 크기(바이트, 최대 5MB). PUT 본문 길이가 이 값과 달라도 스토리지가 거부한다.",
            example = "204800")
    private Long contentLength;

    @NotNull
    @Schema(description = "업로드 대상 유형 (PERFORMANCE_POSTER / PERFORMANCE_DETAIL_IMAGE / CREW_PROFILE / MEMBER_PROFILE / BANNER_IMAGE)")
    private S3RefType s3RefType;
}

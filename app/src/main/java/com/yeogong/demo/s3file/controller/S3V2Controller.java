package com.yeogong.demo.s3file.controller;

import com.yeogong.demo.s3file.dto.PresignRequestV2;
import com.yeogong.demo.s3file.dto.PresignResponseV2;
import com.yeogong.demo.s3file.service.S3Service;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * v2 전용 presign 발급 — 파일을 받지 않고 클라이언트가 보낸 SHA-256·MIME 타입·크기를 서명에 넣는다.
 *
 * <p>요청이 multipart 파일에서 JSON 필드로 바뀌고, 체크섬이 서명 헤더에 들어가 PUT 요청에
 * {@code x-amz-checksum-sha256} 헤더가 반드시 있어야 해서 v1 클라이언트 업로드와 호환되지 않는다. 그래서
 * v1({@link S3Controller})은 그대로 두고 여기서 분기한다(api-versioning 스킬 참고).
 * {@code /api/v2}는 {@link com.yeogong.demo.config.web.ApiVersionPathConfig}의 전역 {@code /api/v1} 대상에서
 * 이 클래스를 빼고 직접 전체 경로를 명시한다.</p>
 */
@Tag(name = "S3 V2", description = "S3 파일 업로드 API (v2 — SHA-256 체크섬 서명)")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v2/s3")
public class S3V2Controller {

    private final S3Service s3Service;

    @Operation(summary = "Presigned URL 발급 (v2, SHA-256 체크섬)",
            description = "파일은 보내지 않습니다. 클라이언트가 계산한 파일 전체의 SHA-256(Base64), MIME 타입, 크기(바이트)를 " +
                    "받아 presigned PUT URL 서명에 그대로 넣습니다. MIME 타입은 image/jpeg·image/png·image/webp만, 크기는 5MB까지 " +
                    "받습니다.\n\n" +
                    "업로드 시 `Content-Type`(요청의 `fileType`), `Content-Length`(요청의 `contentLength`)와 함께 응답의 " +
                    "`checksumSha256` 값을 `x-amz-checksum-sha256` 헤더로 그대로 보내야 합니다. 신고한 값과 다른 파일을 " +
                    "올리거나 헤더가 빠지면 스토리지가 업로드를 거부합니다.\n\n" +
                    "업로드가 끝나면 서버가 파일을 끝까지 디코딩해 실제 이미지인지 비동기로 확인하며, 이미지가 아니면 " +
                    "실패로 기록합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "URL 발급 성공",
            content = @Content(schema = @Schema(implementation = PresignResponseV2.class)))
    @ApiResponse(responseCode = "400", description = "체크섬 형식 오류, 지원하지 않는 MIME 타입, 0 이하 또는 5MB 초과 크기")
    @PostMapping(value = "/presignurl", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PresignResponseV2> requestPreSignUrl(@RequestBody @Valid PresignRequestV2 presignRequest) {
        return ResponseEntity.ok(s3Service.providePresignUrlV2(presignRequest));
    }
}

package com.yeogong.demo.s3file.controller;

import com.yeogong.demo.s3file.dto.PresignRequest;
import com.yeogong.demo.s3file.dto.PresignResponse;
import com.yeogong.demo.s3file.dto.RequestDelete;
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
import org.springframework.web.bind.annotation.*;

@Tag(name = "S3", description = "S3 파일 업로드 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/s3")
public class S3Controller {

    private final S3Service s3Service;

    @Operation(summary = "Presigned URL 발급",
            description = "이미지 파일을 함께 받아 서버가 매직바이트/5MB 용량을 검증한 뒤 " +
                    "Presigned PUT URL과 CDN URL을 발급합니다. 검증 통과 후에도 실제 업로드는 이 요청에 " +
                    "담긴 파일이 아니라, 클라이언트가 presignUrl로 직접 PUT합니다. " +
                    "cdnUrl은 공연/회원 등록 API에 전달하세요.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "URL 발급 성공",
            content = @Content(schema = @Schema(implementation = PresignResponse.class)))
    @PostMapping(value = "/presignurl", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PresignResponse> requestPreSignUrl(@ModelAttribute @Valid PresignRequest presignRequest) {
        return ResponseEntity.ok(s3Service.providePresignUrl(presignRequest));
    }

    @Operation(summary = "S3 파일 삭제 처리",
            description = "CDN URL로부터 S3 key를 추출하여 해당 파일을 soft-delete 처리합니다(DB deleted=true, " +
                    "S3 오브젝트 자체는 지우지 않음). 멱등 처리되므로 같은 요청을 여러 번 보내도 결과는 " +
                    "동일합니다. 대상 key가 없거나 CDN 도메인이 일치하지 않으면 아무 것도 하지 않고 200을 반환합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "삭제 처리 성공")
    @DeleteMapping
    public void requestDelete(@RequestBody @Valid RequestDelete requestDelete) {
        s3Service.deleteS3File(requestDelete.getCdnUrl());
    }
}

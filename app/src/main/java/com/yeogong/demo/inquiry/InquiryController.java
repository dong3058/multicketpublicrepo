package com.yeogong.demo.inquiry;

import com.yeogong.demo.inquiry.dto.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Inquiry", description = "문의 API (CREATOR / MASTER 권한 필요)")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/creator/inquiry")
public class InquiryController {

    private final InquiryService inquiryService;

    @Operation(summary = "문의 생성",
            description = "크리에이터가 새 문의를 등록합니다. " +
                    "공연 중복 의심 시 inquiryType=PERFORMANCE_DUPLICATE, inquiryRefId=공연ID 로 등록합니다.")
    @ApiResponse(responseCode = "200", description = "등록 성공")
    @PostMapping
    public ResponseEntity<Void> create(@Valid @RequestBody InquiryCreateRequest request) {
        inquiryService.create(request);
        return ResponseEntity.ok().build();
    }

    @Operation(
            summary = "내 문의 목록 조회",
            description = "본인이 작성한 문의를 커서 기반으로 조회합니다. " +
                    "cursorId는 직전 응답 마지막 항목의 ID를 전달하며, 첫 페이지는 0을 사용합니다."
    )
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = InquiryListResponse.class)))
    @GetMapping("/list")
    public ResponseEntity<InquiryListResponse> getMyList(@ParameterObject @Valid InquiryListRequest request) {
        return ResponseEntity.ok(inquiryService.getMyList(request));
    }

    @Operation(summary = "내 문의 상세 조회", description = "본인이 작성한 문의의 전체 내용을 조회합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = InquiryDetailResponse.class)))
    @GetMapping("/{id}")
    public ResponseEntity<InquiryDetailResponse> getMyDetail(
            @Parameter(description = "문의 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(inquiryService.getMyDetail(id));
    }
}

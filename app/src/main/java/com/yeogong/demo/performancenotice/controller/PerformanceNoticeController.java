package com.yeogong.demo.performancenotice.controller;

import com.yeogong.demo.performancenotice.dto.PerformanceNoticeCursorResponse;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeItemDto;
import com.yeogong.demo.performancenotice.service.PerformanceNoticeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Performance Notice", description = "공연 공지 조회 API — 그 공연의 결제완료 티켓이 있는 회원만 볼 수 있습니다.")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/performance-notice")
public class PerformanceNoticeController {

    private final PerformanceNoticeService performanceNoticeService;

    @Operation(summary = "공연 공지 목록 조회 (cursor)",
            description = "공연의 공지를 최근 등록순으로 10개씩 조회합니다. cursorId는 직전 응답 마지막 항목의 noticeId입니다(첫 페이지는 생략). " +
                    "그 공연의 결제완료 티켓이 없으면 403입니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = PerformanceNoticeCursorResponse.class)))
    @ApiResponse(responseCode = "403", description = "이 공연의 결제완료(SUCCESS) 주문이 없음 — 없는 공연도 403으로 응답")
    @GetMapping("/{performanceId}")
    public ResponseEntity<PerformanceNoticeCursorResponse> getList(
            @Parameter(description = "공연 ID", required = true, example = "1") @PathVariable Long performanceId,
            @Parameter(description = "커서 — 직전 응답 마지막 항목의 noticeId (첫 페이지는 생략)", example = "42")
            @RequestParam(required = false) Long cursorId) {
        return ResponseEntity.ok(performanceNoticeService.getList(performanceId, cursorId));
    }

    @Operation(summary = "공연 공지 상세 조회", description = "그 공연의 결제완료 티켓이 없으면 403입니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = PerformanceNoticeItemDto.class)))
    @ApiResponse(responseCode = "403", description = "공지가 속한 공연의 결제완료(SUCCESS) 주문이 없음")
    @ApiResponse(responseCode = "404", description = "없는 공지")
    @GetMapping("/detail/{noticeId}")
    public ResponseEntity<PerformanceNoticeItemDto> getDetail(
            @Parameter(description = "공지 ID", required = true, example = "42") @PathVariable Long noticeId) {
        return ResponseEntity.ok(performanceNoticeService.getDetail(noticeId));
    }
}

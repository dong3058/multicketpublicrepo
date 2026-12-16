package com.yeogong.demo.performancenotice.controller;

import com.yeogong.demo.performancenotice.dto.PerformanceNoticeCreateRequest;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeCursorResponse;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeItemDto;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeUpdateRequest;
import com.yeogong.demo.performancenotice.service.PerformanceNoticeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Creator Performance Notice", description = "창작자 공연 공지 API — 직접 등록한 공연에만 작성·수정·삭제·조회할 수 있습니다 (CREATOR / MASTER 권한 필요)")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/creator/performance-notice")
public class CreatorPerformanceNoticeController {

    private final PerformanceNoticeService performanceNoticeService;

    @Operation(summary = "공연 공지 등록",
            description = "직접 등록한 공연에 공지를 등록합니다. ticketDateId를 지정하면 그 회차 예매자에게만, 생략하면 공연 전체 " +
                    "예매자에게 푸시 알림이 갑니다. 알림 대상은 결제완료 주문이 있고 주문 관련 알림 수신을 켠 회원입니다. " +
                    "알림은 최초 등록 때만 보내며 수정해도 다시 보내지 않습니다. 본인 공연이 아니면 403, " +
                    "이 공연의 회차가 아닌 ticketDateId면 400입니다.")
    @ApiResponse(responseCode = "200", description = "등록 성공",
            content = @Content(schema = @Schema(implementation = PerformanceNoticeItemDto.class)))
    @ApiResponse(responseCode = "400", description = "제목·본문 누락, 제목 100자 초과, 또는 이 공연의 회차가 아니거나 삭제된 ticketDateId")
    @ApiResponse(responseCode = "403", description = "본인이 등록한 공연이 아님(KOPIS 수집 공연 포함)")
    @ApiResponse(responseCode = "404", description = "없는 공연 또는 삭제된 공연")
    @PostMapping("/{performanceId}")
    public ResponseEntity<PerformanceNoticeItemDto> create(
            @Parameter(description = "공연 ID", required = true, example = "1") @PathVariable Long performanceId,
            @RequestBody @Valid PerformanceNoticeCreateRequest request) {
        return ResponseEntity.ok(performanceNoticeService.create(performanceId, request));
    }

    @Operation(summary = "공연 공지 목록 조회 (cursor)",
            description = "공연의 공지를 최근 등록순으로 10개씩 조회합니다. cursorId는 직전 응답 마지막 항목의 noticeId입니다(첫 페이지는 생략).")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = PerformanceNoticeCursorResponse.class)))
    @ApiResponse(responseCode = "403", description = "본인이 등록한 공연이 아님(KOPIS 수집 공연 포함)")
    @ApiResponse(responseCode = "404", description = "없는 공연")
    @GetMapping("/{performanceId}")
    public ResponseEntity<PerformanceNoticeCursorResponse> getList(
            @Parameter(description = "공연 ID", required = true, example = "1") @PathVariable Long performanceId,
            @Parameter(description = "커서 — 직전 응답 마지막 항목의 noticeId (첫 페이지는 생략)", example = "42")
            @RequestParam(required = false) Long cursorId) {
        return ResponseEntity.ok(performanceNoticeService.getListForWriter(performanceId, cursorId));
    }

    @Operation(summary = "공연 공지 상세 조회")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = PerformanceNoticeItemDto.class)))
    @ApiResponse(responseCode = "403", description = "본인 공연의 공지가 아님")
    @ApiResponse(responseCode = "404", description = "없는 공지")
    @GetMapping("/detail/{noticeId}")
    public ResponseEntity<PerformanceNoticeItemDto> getDetail(
            @Parameter(description = "공지 ID", required = true, example = "42") @PathVariable Long noticeId) {
        return ResponseEntity.ok(performanceNoticeService.getDetailForWriter(noticeId));
    }

    @Operation(summary = "공연 공지 수정", description = "제목·본문만 수정합니다. 대상 회차는 바꿀 수 없고 알림도 다시 보내지 않습니다.")
    @ApiResponse(responseCode = "200", description = "수정 성공",
            content = @Content(schema = @Schema(implementation = PerformanceNoticeItemDto.class)))
    @ApiResponse(responseCode = "400", description = "제목·본문 누락 또는 제목 100자 초과")
    @ApiResponse(responseCode = "403", description = "본인 공연의 공지가 아님")
    @ApiResponse(responseCode = "404", description = "없는 공지")
    @PutMapping("/detail/{noticeId}")
    public ResponseEntity<PerformanceNoticeItemDto> update(
            @Parameter(description = "공지 ID", required = true, example = "42") @PathVariable Long noticeId,
            @RequestBody @Valid PerformanceNoticeUpdateRequest request) {
        return ResponseEntity.ok(performanceNoticeService.update(noticeId, request));
    }

    @Operation(summary = "공연 공지 삭제", description = "공지를 완전히 삭제합니다(복구 불가).")
    @ApiResponse(responseCode = "200", description = "삭제 성공")
    @ApiResponse(responseCode = "403", description = "본인 공연의 공지가 아님")
    @ApiResponse(responseCode = "404", description = "없는 공지")
    @DeleteMapping("/detail/{noticeId}")
    public ResponseEntity<Void> delete(
            @Parameter(description = "공지 ID", required = true, example = "42") @PathVariable Long noticeId) {
        performanceNoticeService.delete(noticeId);
        return ResponseEntity.ok().build();
    }
}

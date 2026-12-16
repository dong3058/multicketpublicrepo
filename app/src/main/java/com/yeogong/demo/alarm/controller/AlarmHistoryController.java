package com.yeogong.demo.alarm.controller;

import com.yeogong.demo.alarm.dto.AlarmHistoryCursorResponse;
import com.yeogong.demo.alarm.dto.AlarmReadStatusResponse;
import com.yeogong.demo.alarm.service.AlarmHistoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Alarm History", description = "받은 푸시 알림 이력 조회·읽음 처리 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/alarm")
public class AlarmHistoryController {

    private final AlarmHistoryService alarmHistoryService;

    @Operation(summary = "내 알림 이력 조회 (cursor)",
            description = "로그인한 회원이 받은 알림을 최신순으로 20개씩 조회합니다. cursorId는 직전 응답 마지막 항목의 alarmId입니다" +
                    "(첫 페이지는 생략). 항목은 제목(subject)·본문(body)·출처(sourceType, sourceId)·읽음 여부(read)·" +
                    "생성 시각(createdAt)으로 구성됩니다. 출처는 sourceType이 ORDER면 주문 id, PERFORMANCE_NOTICE면 공지 id입니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AlarmHistoryCursorResponse.class)))
    @GetMapping("/history")
    public ResponseEntity<AlarmHistoryCursorResponse> getMyList(
            @Parameter(description = "커서 — 직전 응답 마지막 항목의 alarmId (첫 페이지는 생략)", example = "120")
            @RequestParam(required = false) Long cursorId) {
        return ResponseEntity.ok(alarmHistoryService.getMyList(cursorId));
    }

    @Operation(summary = "알림 읽음 여부 조회",
            description = "푸시를 받은 기기가 알림을 띄우기 전에 호출합니다. alarmId는 푸시 data의 alarmId입니다. " +
                    "read=true면 이미 읽은 알림이므로 띄우지 않고, false면 띄운 뒤 읽음 처리 API를 호출합니다. " +
                    "서버는 전송이 끝났다고 확인될 때까지 같은 알림을 다시 보낼 수 있어, 이 확인으로 중복 표시를 막습니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AlarmReadStatusResponse.class)))
    @ApiResponse(responseCode = "404", description = "없거나 본인 알림이 아님")
    @GetMapping("/{alarmId}/read")
    public ResponseEntity<AlarmReadStatusResponse> getReadStatus(
            @Parameter(description = "알림 id (푸시 data의 alarmId)", required = true, example = "120")
            @PathVariable Long alarmId) {
        return ResponseEntity.ok(alarmHistoryService.getReadStatus(alarmId));
    }

    @Operation(summary = "알림 읽음 처리",
            description = "알림을 읽음으로 표시합니다. 이미 읽은 알림에 다시 호출해도 200입니다.")
    @ApiResponse(responseCode = "200", description = "처리 성공",
            content = @Content(schema = @Schema(implementation = AlarmReadStatusResponse.class)))
    @ApiResponse(responseCode = "404", description = "없거나 본인 알림이 아님")
    @PatchMapping("/{alarmId}/read")
    public ResponseEntity<AlarmReadStatusResponse> markRead(
            @Parameter(description = "알림 id (푸시 data의 alarmId)", required = true, example = "120")
            @PathVariable Long alarmId) {
        return ResponseEntity.ok(alarmHistoryService.markRead(alarmId));
    }
}

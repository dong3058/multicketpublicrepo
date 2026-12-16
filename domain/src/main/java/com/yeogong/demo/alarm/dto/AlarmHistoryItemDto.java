package com.yeogong.demo.alarm.dto;

import com.yeogong.demo.alarm.AlarmSourceType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "알림 이력 항목")
public record AlarmHistoryItemDto(
        @Schema(description = "알림 id — 푸시 data의 alarmId와 같은 값. 다음 페이지 조회 시 cursorId로 전달", example = "120")
        Long alarmId,
        @Schema(description = "제목", example = "위키드 구매 완료")
        String subject,
        @Schema(description = "본문", example = "55,000원이 결제되었습니다")
        String body,
        @Schema(description = "알림 출처 종류 — ORDER(주문 알림), PERFORMANCE_NOTICE(공연 공지 알림)", example = "ORDER")
        AlarmSourceType sourceType,
        @Schema(description = "출처 id — sourceType이 ORDER면 주문 id, PERFORMANCE_NOTICE면 공지 id", example = "345")
        Long sourceId,
        @Schema(description = "읽음 여부", example = "false")
        boolean read,
        @Schema(description = "알림 생성 시각")
        LocalDateTime createdAt
) {
}

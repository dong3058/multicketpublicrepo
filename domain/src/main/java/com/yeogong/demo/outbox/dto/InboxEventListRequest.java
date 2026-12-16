package com.yeogong.demo.outbox.dto;

import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.OutboxEventType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Schema(description = "inbox 이벤트 목록 조회 요청 (커서 페이지네이션)")
public class InboxEventListRequest {

    @Min(0)
    @Schema(description = "커서 ID — 직전 응답 마지막 항목 ID (첫 페이지는 0)", example = "0")
    private Long cursorId = 0L;

    @Schema(description = "처리 상태 필터 (RECEIVED/DONE/FAILED/IGNORED) — 미지정 시 전체 조회")
    private InboxEventStatus status;

    @Schema(description = "이벤트 타입 필터")
    private OutboxEventType eventType;
}

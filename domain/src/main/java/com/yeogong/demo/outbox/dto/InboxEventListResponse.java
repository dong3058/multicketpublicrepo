package com.yeogong.demo.outbox.dto;

import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.OutboxEventType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "inbox 이벤트 목록 조회 응답")
public class InboxEventListResponse {

    @Schema(description = "inbox 이벤트 목록")
    private final List<InboxEventListDto> data;

    @Schema(description = "다음 페이지 존재 여부")
    private final Boolean hasNext;

    // task.md 1번 — InboxEventListRequest의 선택 필터를 응답에도 그대로 되돌려준다.
    @Schema(description = "적용된 처리 상태 필터")
    private final InboxEventStatus appliedStatus;

    @Schema(description = "적용된 이벤트 타입 필터")
    private final OutboxEventType appliedEventType;

    public InboxEventListResponse(List<InboxEventListDto> data, Boolean hasNext) {
        this(data, hasNext, null, null);
    }

    public InboxEventListResponse(List<InboxEventListDto> data, Boolean hasNext,
                                   InboxEventStatus appliedStatus, OutboxEventType appliedEventType) {
        this.data = data;
        this.hasNext = hasNext;
        this.appliedStatus = appliedStatus;
        this.appliedEventType = appliedEventType;
    }
}

package com.yeogong.demo.creator.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

/**
 * 일괄 티켓 수령 처리 결과 — 원자적 롤백 대신, 하나가 실패해도 나머지는 계속 처리한 뒤 성공·실패
 * 목록을 함께 반환한다(task.md 6-6, {@code CreatorService.markTicketReceivedBulk} 참고).
 */
@Getter
@Schema(description = "일괄 티켓 수령 처리 결과")
public class BulkTicketReceivedResponse {

    @Schema(description = "처리에 성공한 주문 ID 목록")
    private final List<Long> succeededOrderIds;

    @Schema(description = "처리에 실패한 주문 목록 (사유 포함)")
    private final List<FailedItem> failed;

    public BulkTicketReceivedResponse(List<Long> succeededOrderIds, List<FailedItem> failed) {
        this.succeededOrderIds = succeededOrderIds;
        this.failed = failed;
    }

    @Schema(description = "일괄 처리 실패 항목")
    public record FailedItem(
            @Schema(description = "실패한 주문 ID") Long orderId,
            @Schema(description = "실패 사유", example = "이미 티켓 수령 처리가 완료되어 변경할 수 없습니다.") String reason
    ) {}
}

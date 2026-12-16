package com.yeogong.demo.creator.dto;

import com.yeogong.demo.creator.ReservationHistorySortOption;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * task.md 1번 + (추가 지시 2번) — 창작자 전체 예매자 통합 목록(GET /creator/reservations/list/{cursorId},
 * 공연 하나로 좁히지 않는 화면) 전용 응답. cursorId 의미가 다른 화면들과 다르다는 점이 핵심이다:
 * 여기서는 "직전 페이지 마지막 항목의 orderId"가 아니라 "지금까지 건너뛴 개수(offset)"다. 4가지
 * 정렬 옵션 중 orderId 순서와 일치하지 않는 것(공연일 기준 정렬)도 있어서, orderId를 커서로 쓰면
 * 페이지를 넘길 때 항목이 중복되거나 빠질 수 있기 때문이다(offset 기반이면 정렬 기준이 무엇이든
 * 항상 정확하다). 첫 페이지는 여전히 cursorId=0이고, 다음 페이지는 nextCursorId를 그대로 다음
 * 요청의 cursorId로 넘기면 된다.
 */
@Schema(description = "창작자 전체 예매자 통합 목록 응답 — cursorId는 orderId가 아니라 offset(건너뛴 개수)이다")
public class CreatorReservationHistoryResponse {

    @Schema(description = "예매내역 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    public List<CreatorReservationHistoryRowDto> reservations;

    @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    public Boolean hasNext;

    @Schema(description = "다음 페이지 조회 시 cursorId로 그대로 전달할 값 (hasNext=false면 의미 없음)")
    public Long nextCursorId;

    @Schema(description = "적용된 정렬 옵션")
    public ReservationHistorySortOption appliedSort;

    @Schema(description = "적용된 티켓 수령 여부 필터")
    public Boolean appliedTicketReceived;

    @Schema(description = "적용된 공연(performanceId) 필터 — 생략하면 창작자의 모든 공연 대상")
    public Long appliedPerformanceId;

    public CreatorReservationHistoryResponse(List<CreatorReservationHistoryRowDto> reservations, Boolean hasNext,
                                              Long nextCursorId, ReservationHistorySortOption appliedSort,
                                              Boolean appliedTicketReceived, Long appliedPerformanceId) {
        this.reservations = reservations;
        this.hasNext = hasNext;
        this.nextCursorId = nextCursorId;
        this.appliedSort = appliedSort;
        this.appliedTicketReceived = appliedTicketReceived;
        this.appliedPerformanceId = appliedPerformanceId;
    }
}

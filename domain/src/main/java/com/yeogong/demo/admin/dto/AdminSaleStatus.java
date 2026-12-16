package com.yeogong.demo.admin.dto;

import java.time.LocalDateTime;

/**
 * 관리자 공연 통계 — 회차(ticketDate) 하나의 판매 상태.
 *
 * <p>회차가 속한 시즌의 시작일 전이면 {@link #UPCOMING}, 그 회차 일시(enableDate)가 아직 지나지 않았으면
 * (now <= enableDate) {@link #ON_SALE}, 지났으면 {@link #CLOSED}다. 공연 start_date는 활성 시즌 값이라 지난 시즌
 * 회차를 판정할 때 쓰면 안 되므로, 시작일은 호출부가 시즌 기준으로 넘긴다.</p>
 *
 * <p>이 판정은 실제 구매 가능 여부({@code TicketPurchaseService}의 {@code now.isBefore(enableDate)})와
 * 별개다 — 창작자가 공연별로 설정하는 예매 마감 시간({@code performance.limitTime}, 회차 몇 분 전까지만
 * 구매 가능)은 선택값이라 여기서는 반영하지 않고, 회차 일시 자체만을 기준으로 "이 회차가 아직 상영 전인가"만
 * 본다.</p>
 */
public enum AdminSaleStatus {
    /** 판매예정 — 아직 시즌 시작일 전 */
    UPCOMING,
    /** 판매중 — 회차 일시가 아직 지나지 않음(now <= enableDate) */
    ON_SALE,
    /** 판매종료 — 회차 일시가 지남(now > enableDate) */
    CLOSED;

    public static AdminSaleStatus of(LocalDateTime seasonStartDate, LocalDateTime enableDate, LocalDateTime now) {
        if (seasonStartDate != null && now.isBefore(seasonStartDate)) {
            return UPCOMING;
        }
        return now.isAfter(enableDate) ? CLOSED : ON_SALE;
    }
}

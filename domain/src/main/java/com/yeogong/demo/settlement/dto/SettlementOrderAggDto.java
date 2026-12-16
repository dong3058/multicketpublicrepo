package com.yeogong.demo.settlement.dto;

import lombok.Getter;

import java.time.LocalDateTime;

/**
 * 정산 자동 배치 전용 집계 DTO — order를 (공연, 회차 id) 단위로 그룹 집계한 결과 1행. {@code enableDate}는
 * 정산 row에 남길 회차 일시(표시용)다.
 *
 * <p>{@code paidAmount}는 이미 할인 적용 후 실제 결제 확정 금액이다({@code Order#getOriginalPaidAmount}
 * 자바독 참고). 수수료는 여기서 계산하지 않는다 — 정산 당시 수수료율로
 * {@code SettlementMemo.calculate}가 정산 생성 시점에 계산한다.</p>
 */
@Getter
public class SettlementOrderAggDto {

    private final Long performanceId;
    private final Long ticketDateId;
    private final LocalDateTime enableDate;
    private final Long paidAmount;
    private final Long cancelAmount;

    public SettlementOrderAggDto(Long performanceId, Long ticketDateId, LocalDateTime enableDate, Long paidAmount,
                                  Long cancelAmount) {
        this.performanceId = performanceId;
        this.ticketDateId = ticketDateId;
        this.enableDate = enableDate;
        this.paidAmount = paidAmount;
        this.cancelAmount = cancelAmount;
    }
}

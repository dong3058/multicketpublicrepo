package com.yeogong.demo.creator.dto;

import com.yeogong.demo.settlement.SettlementMemo;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 정산 요약 계산 전용 경량 집계 DTO. 회차(enableDate)별로 DB에서 미리 합산된 결과 1행(SUCCESS/CANCEL 통합). */
@Getter
public class ReservationOrderAggDto {

    private final LocalDateTime enableDate;
    private final Long paidAmount;
    private final Long cancelAmount;
    private final Long discountAmount;
    /** 수수료율(%) — 정산 수수료율({@code settlement.fee-rate}, 기본 6.5)과 같은 값. */
    private final BigDecimal feeRate;
    /** 수수료 — paidAmount × feeRate. 실제 정산(Settlement) 생성과 같은 계산식이다. */
    private final Long platformFee;
    /** 하위 호환용 — 수수료를 단일 비율로 합친 뒤로는 항상 0이다. */
    private final Long pgFee;

    /**
     * @param paidAmount   해당 회차(enableDate)의 {@code SUM(order.paid_amount)} — SUCCESS/CANCEL 상태를
     *                     나누지 않고 한 번에 합산한다. 취소된 주문은 이미 paid_amount가 환불된 만큼
     *                     줄어들어 있어(전액환불이면 0), 상태로 따로 나누지 않아도 결제 유지분만 남는다.
     *                     날짜 기반 취소 위약금(환불되지 않고 남는 부분)도 이미 여기 포함되어 있다 —
     *                     별도 취소수수료 필드로 다시 빼면 이중 차감이 된다({@link ReservationSessionSummaryDto}).
     * @param cancelAmount 해당 회차의 {@code SUM(order.cancel_amount)} — 환불된 금액 합계.
     *                     관람일까지 남은 일수 기반 환불 비율({@code Order#calculateRefundAmount})로 미리 계산한
     *                     값을 {@code Order.cancelOrder(LocalDateTime, long)}이 취소 시점에 그대로 확정한
     *                     값이라 여기서 다시 계산하지 않는다.
     * @param discountAmount 해당 회차의 {@code SUM(order.discount_amount)} — 할인 금액 합계(참고용
     *                     표시 항목, 정산액 계산에는 쓰이지 않는다 — 할인은 이미 paidAmount 계산 전에
     *                     반영돼 있다). 이 컬럼이 생기기 전 과거 주문은 null이라 DB에서 0으로 coalesce된다.
     * @param feeRate    수수료율(%) — {@code settlement.fee-rate} 설정값을 쿼리 상수로 그대로 전달받는다.
     *                     정산 대상 금액인 paidAmount에 적용한다(이미 고객에게 환불된 cancelAmount에는 적용하지
     *                     않는다). 실제 정산 생성({@code SettlementMemo.calculate})과 같은 계산식이라 창작자가
     *                     보는 예상 정산금액과 실제 Settlement 생성 결과가 어긋나지 않는다.
     */
    public ReservationOrderAggDto(LocalDateTime enableDate, Long paidAmount, Long cancelAmount,
                                  Long discountAmount, BigDecimal feeRate) {
        this.enableDate = enableDate;
        this.paidAmount = paidAmount;
        this.cancelAmount = cancelAmount;
        this.discountAmount = discountAmount != null ? discountAmount : 0L;

        long paid = paidAmount != null ? paidAmount : 0L;
        this.feeRate = feeRate;
        this.platformFee = SettlementMemo.calculateFee(paid, feeRate);
        this.pgFee = 0L;
    }
}

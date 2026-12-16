package com.yeogong.demo.creator;

import com.yeogong.demo.creator.dto.ReservationOrderAggDto;
import com.yeogong.demo.creator.dto.ReservationSessionSummaryDto;
import com.yeogong.demo.creator.dto.ReservationSummaryDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReservationSummaryDtoTest {

    private static final LocalDateTime PERF_DATE = LocalDateTime.of(2025, 8, 1, 19, 0);
    private static final String TITLE = "테스트 공연";

    /**
     * 실제 쿼리는 회차(enableDate) 하나당 paidAmount/cancelAmount가 이미 합산된 행 1개를 반환하므로,
     * 같은 날짜에 SUCCESS·CANCEL이 섞여 있어도 여기서 하나의 agg로 합쳐서 표현한다.
     */
    private ReservationOrderAggDto agg(LocalDateTime enableDate, Long paidAmount, Long cancelAmount) {
        return new ReservationOrderAggDto(enableDate, paidAmount, cancelAmount, 0L, BigDecimal.ZERO);
    }

    private ReservationOrderAggDto success(Long paidAmount) {
        return agg(PERF_DATE, paidAmount, 0L);
    }

    private ReservationOrderAggDto cancel(Long cancelAmount) {
        return agg(PERF_DATE, 0L, cancelAmount);
    }

    private ReservationSessionSummaryDto onlySession(ReservationSummaryDto summary) {
        assertThat(summary.getSession()).isNotNull();
        return summary.getSession();
    }

    @Nested
    @DisplayName("기본 필드")
    class BasicFields {

        @Test
        @DisplayName("빈 목록 → session은 null")
        void emptyList_noSession() {
            ReservationSummaryDto summary = ReservationSummaryDto.from(TITLE, List.of());
            assertThat(summary.getPerformanceTitle()).isEqualTo(TITLE);
            assertThat(summary.getSession()).isNull();
        }

        @Test
        @DisplayName("공연명과 세션의 enableDate가 그대로 반환된다")
        void titleAndDate_returnedCorrectly() {
            ReservationSummaryDto summary = ReservationSummaryDto.from(TITLE, List.of(success(10_000L)));
            assertThat(summary.getPerformanceTitle()).isEqualTo(TITLE);
            assertThat(onlySession(summary).getEnableDate()).isEqualTo(PERF_DATE);
        }
    }

    @Nested
    @DisplayName("총 결제 금액 (totalPaymentAmount)")
    class TotalPaymentAmount {

        @Test
        @DisplayName("order.paidAmount(이미 할인 반영된 확정 금액)를 그대로 사용한다")
        void discountedSuccess_usesPaidAmountAsIs() {
            // paidAmount는 order.recordPaidAmount()로 이미 할인까지 반영해 확정된 값이라고 가정한다.
            assertThat(onlySession(ReservationSummaryDto.from(TITLE, List.of(
                    success(15_000L) // 예: 원가 10_000 + 10_000 * 90% 등 여러 주문의 DB SUM 결과라고 가정
            ))).getTotalPaymentAmount()).isEqualTo(15_000L);
        }

        @Test
        @DisplayName("CANCEL만 있으면 totalPaymentAmount = 0")
        void onlyCancel_paymentIsZero() {
            assertThat(onlySession(ReservationSummaryDto.from(TITLE, List.of(
                    cancel(5_000L)
            ))).getTotalPaymentAmount()).isEqualTo(0L);
        }

        @Test
        @DisplayName("SUCCESS·CANCEL이 섞인 회차 → totalPaymentAmount는 paidAmount 그대로(이미 환불분 제외됨)")
        void mixedSession_paymentAmountExcludesRefunded() {
            // 같은 회차에 SUCCESS 10_000짜리 주문과, 전액환불된 CANCEL 5_000짜리 주문이 있다고 가정.
            // DB에서는 이미 하나의 행으로 SUM(paid_amount)=10_000, SUM(cancel_amount)=5_000으로 합산되어 온다.
            assertThat(onlySession(ReservationSummaryDto.from(TITLE, List.of(
                    agg(PERF_DATE, 10_000L, 5_000L)
            ))).getTotalPaymentAmount()).isEqualTo(10_000L);
        }
    }

    @Nested
    @DisplayName("총 환불 금액 (totalRefundAmount)")
    class TotalRefundAmount {

        @Test
        @DisplayName("cancelAmount 그대로 반환된다")
        void cancelAmount_returnedAsIs() {
            assertThat(onlySession(ReservationSummaryDto.from(TITLE, List.of(
                    cancel(30_000L)
            ))).getTotalRefundAmount()).isEqualTo(30_000L);
        }

        @Test
        @DisplayName("SUCCESS만 있으면 totalRefundAmount = 0")
        void onlySuccess_refundIsZero() {
            assertThat(onlySession(ReservationSummaryDto.from(TITLE, List.of(
                    success(10_000L)
            ))).getTotalRefundAmount()).isEqualTo(0L);
        }
    }

    @Nested
    @DisplayName("최종 정산 금액 (finalSettlementAmount) — paidAmount 기준, totalRefund는 이미 반영돼 있어 다시 빼지 않는다")
    class FinalSettlement {

        @Test
        @DisplayName("수수료 0% 기준: 정산 = paidAmount 그대로 (totalRefund는 표시용일 뿐 차감하지 않는다)")
        void zeroFee_settlementEqualsPaidAmount() {
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from(TITLE, List.of(
                    agg(PERF_DATE, 50_000L, 20_000L)
            )));
            assertThat(session.getTotalPaymentAmount()).isEqualTo(50_000L);
            assertThat(session.getTotalRefundAmount()).isEqualTo(20_000L);
            assertThat(session.getTotalPlatformFee()).isEqualTo(0L);
            assertThat(session.getFinalSettlementAmount()).isEqualTo(50_000L);
        }

        @Test
        @DisplayName("SUCCESS만 있을 때: finalSettlement = totalPayment")
        void allSuccess_settlementEqualsPayment() {
            assertThat(onlySession(ReservationSummaryDto.from(TITLE, List.of(
                    success(40_000L)
            ))).getFinalSettlementAmount()).isEqualTo(40_000L);
        }

        @Test
        @DisplayName("CANCEL만 있을 때(전액환불): paidAmount가 0이라 finalSettlement도 0")
        void allCancel_settlementIsZero() {
            assertThat(onlySession(ReservationSummaryDto.from(TITLE, List.of(
                    cancel(10_000L)
            ))).getFinalSettlementAmount()).isEqualTo(0L);
        }

        @Test
        @DisplayName("날짜 기반 취소 위약금(=paidAmount에 남은 금액)은 정산액에서 다시 빠지지 않는다 — 이중 차감 방지")
        void retainedCancellationPenalty_isNotDoubleSubtracted() {
            // 관람일 임박 취소로 80%만 환불된 상황: 원금 10_000 중 2_000은 환불되지 않고 남는다.
            // DB 집계는 paidAmount(=2_000, 위약금 포함), cancelAmount(=8_000, 실제 환불액)로 이미 합산돼 온다.
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from(TITLE, List.of(
                    agg(PERF_DATE, 2_000L, 8_000L)
            )));
            assertThat(session.getTotalPaymentAmount()).isEqualTo(2_000L);
            assertThat(session.getTotalRefundAmount()).isEqualTo(8_000L);
            assertThat(session.getTotalPlatformFee()).isEqualTo(0L);
            // totalRefund(8_000)를 또 빼면 음수(-6_000)가 되어야 하지만, paidAmount(2_000)에 이미
            // 반영돼 있으므로 정산액은 남은 2_000원 그대로다.
            assertThat(session.getFinalSettlementAmount()).isEqualTo(2_000L);
        }

        @Test
        @DisplayName("수수료율 6.5%는 정산 대상 금액(paidAmount)을 기준으로 계산되어 차감된다")
        void feeRate_appliesToPaidAmountOnly() {
            // paidAmount(=2_000, 위약금 포함)에 수수료 6.5% → 130원 차감. 이미 환불된 8_000원에는
            // 수수료를 적용하지 않는다 — 고객에게 돌아간 돈이라 뗄 대상이 아니다.
            ReservationOrderAggDto agg = new ReservationOrderAggDto(PERF_DATE, 2_000L, 8_000L, 0L, new BigDecimal("6.5"));
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from(TITLE, List.of(agg)));

            assertThat(session.getFeeRate()).isEqualByComparingTo("6.5");
            assertThat(session.getTotalPlatformFee()).isEqualTo(130L); // 2_000 * 6.5%
            assertThat(session.getFinalSettlementAmount()).isEqualTo(1_870L); // 2_000 - 130
        }

        @Test
        @DisplayName("단일 수수료율 6.5%만 차감되고 PG 수수료는 항상 0이다 (실제 Settlement 계산과 동일한 공식)")
        void singleFeeRate_pgFeeAlwaysZero() {
            // paidAmount(=10_000) × 6.5% = 650원 차감.
            ReservationOrderAggDto agg = new ReservationOrderAggDto(PERF_DATE, 10_000L, 0L, 0L, new BigDecimal("6.5"));
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from(TITLE, List.of(agg)));

            assertThat(session.getTotalPlatformFee()).isEqualTo(650L);
            assertThat(session.getTotalPgFee()).isEqualTo(0L);
            assertThat(session.getFinalSettlementAmount()).isEqualTo(9_350L); // 10_000 - 650
        }
    }

}

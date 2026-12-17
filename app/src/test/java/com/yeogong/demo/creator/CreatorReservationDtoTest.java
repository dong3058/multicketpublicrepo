package com.yeogong.demo.creator;

import com.yeogong.demo.creator.dto.CreatorReservationDto;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class CreatorReservationDtoTest {

    private static final LocalDateTime ANY_DATE = LocalDateTime.of(2025, 7, 1, 19, 0);
    private static final LocalDateTime ANY_ORDER_DATE = LocalDateTime.of(2025, 6, 1, 10, 0);

    private CreatorReservationDto dto(String phone) {
        return new CreatorReservationDto("pk-1", "test@test.com", phone,
                ANY_DATE, 2L, 10_000L, 0L, 0L, ANY_ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
    }

    @Nested
    @DisplayName("전화번호 마스킹")
    class PhoneMasking {

        @Test
        @DisplayName("표준 형식(010-XXXX-XXXX) → 끝 4자리만 노출")
        void standardFormat_showsLast4Digits() {
            assertThat(dto("010-1234-5678").getMaskedPhone()).isEqualTo("***-****-5678");
        }

        @Test
        @DisplayName("대시 없는 11자리 → 끝 4자리만 노출")
        void noDash11Digits_showsLast4() {
            assertThat(dto("01012345678").getMaskedPhone()).isEqualTo("***-****-5678");
        }

        @Test
        @DisplayName("끝 4자리가 다른 번호도 올바르게 마스킹된다")
        void differentLast4_showsCorrectDigits() {
            assertThat(dto("010-9999-0001").getMaskedPhone()).isEqualTo("***-****-0001");
        }

        @Test
        @DisplayName("null → '****' 반환")
        void nullPhone_returnsFourStars() {
            assertThat(dto(null).getMaskedPhone()).isEqualTo("****");
        }

        @Test
        @DisplayName("4자리 미만 → '****' 반환")
        void shorterThanFour_returnsFourStars() {
            assertThat(dto("123").getMaskedPhone()).isEqualTo("****");
            assertThat(dto("").getMaskedPhone()).isEqualTo("****");
            assertThat(dto("12").getMaskedPhone()).isEqualTo("****");
        }

        @Test
        @DisplayName("정확히 4자리 → 전체가 끝 4자리로 표시된다")
        void exactlyFourChars_showsAll() {
            assertThat(dto("5678").getMaskedPhone()).isEqualTo("***-****-5678");
        }
    }

    @Nested
    @DisplayName("기타 필드")
    class OtherFields {

        @Test
        @DisplayName("paymentId, 이메일이 그대로 반환된다")
        void paymentIdAndEmail_returnedAsIs() {
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-42", "user@example.com", "010-1234-5678",
                    ANY_DATE, 3L, 15_000L, 0L, 0L, ANY_ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            assertThat(d.getPaymentId()).isEqualTo("pk-42");
            assertThat(d.getEmail()).isEqualTo("user@example.com");
        }

        @Test
        @DisplayName("enableDate, totalTicketCount, orderCreatedDate가 그대로 반환된다")
        void enableDateAndCount_returnedAsIs() {
            LocalDateTime perfDate = LocalDateTime.of(2025, 8, 15, 20, 0);
            LocalDateTime orderDate = LocalDateTime.of(2025, 7, 1, 9, 30);
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-0000-1234",
                    perfDate, 5L, 20_000L, 0L, 0L, orderDate, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            assertThat(d.getEnableDate()).isEqualTo(perfDate);
            assertThat(d.getTotalTicketCount()).isEqualTo(5L);
            assertThat(d.getOrderCreatedDate()).isEqualTo(orderDate);
        }
    }

    @Nested
    @DisplayName("할인가 (discountAmount)")
    class DiscountAmount {

        @Test
        @DisplayName("주어진 값이 그대로 반환된다")
        void givenValue_returnedAsIs() {
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 8_000L, 0L, 2_000L, ANY_ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            assertThat(d.getDiscountAmount()).isEqualTo(2_000L);
        }

        @Test
        @DisplayName("null(컬럼 도입 이전 과거 주문) → 0으로 대체된다")
        void nullValue_defaultsToZero() {
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 10_000L, 0L, null, ANY_ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            assertThat(d.getDiscountAmount()).isEqualTo(0L);
        }
    }

    @Nested
    @DisplayName("할인가/결제금액 (paymentAmount) — paidAmount + cancelAmount 재구성")
    class PaymentAmountReconstruction {

        @Test
        @DisplayName("취소 이력이 없으면 paymentAmount = paidAmount")
        void noCancellation_paymentAmountEqualsPaidAmount() {
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 10_000L, 0L, 0L, ANY_ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            assertThat(d.getPaymentAmount()).isEqualTo(10_000L);
            assertThat(d.getRefundAmount()).isEqualTo(0L);
        }

        @Test
        @DisplayName("전액 취소 후에는 paidAmount=0, cancelAmount=원금 → paymentAmount는 원금으로 복원된다")
        void fullyCancelled_paymentAmountReconstructedFromCancelAmount() {
            // Order.cancelOrder(LocalDateTime, long)이 전액환불 처리하면 paidAmount는 0, cancelAmount는 원래 결제액이 된다.
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 0L, 10_000L, 0L, ANY_ORDER_DATE, TicketOrderStatus.CANCEL, BigDecimal.ZERO);
            assertThat(d.getPaymentAmount()).isEqualTo(10_000L);
            assertThat(d.getRefundAmount()).isEqualTo(10_000L);
        }
    }

    @Nested
    @DisplayName("취소수수료 (cancelFee) — order.paidAmount(날짜 기반 환불 비율 반영 후 잔액)를 그대로 사용")
    class CancelFee {

        @Test
        @DisplayName("SUCCESS 건은 paidAmount가 남아있어도 취소가 아니므로 cancelFee = 0")
        void successOrder_cancelFeeIsZero() {
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 10_000L, 0L, 0L, ANY_ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            assertThat(d.getCancelFee()).isEqualTo(0L);
        }

        @Test
        @DisplayName("전액 환불 CANCEL 건은 남은 paidAmount가 0이므로 cancelFee = 0")
        void fullyCancelled_cancelFeeIsZero() {
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 0L, 10_000L, 0L, ANY_ORDER_DATE, TicketOrderStatus.CANCEL, BigDecimal.ZERO);
            assertThat(d.getCancelFee()).isEqualTo(0L);
        }

        @Test
        @DisplayName("부분 환불(날짜 기반 위약금 발생) CANCEL 건 → cancelFee = 환불되지 않고 남은 paidAmount")
        void partiallyCancelled_cancelFeeEqualsRetainedPaidAmount() {
            // 관람일 5일 전 취소(80% 환불) 가정: 원금 10_000 중 8_000 환불, 2_000이 위약금으로 남음
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 2_000L, 8_000L, 0L, ANY_ORDER_DATE, TicketOrderStatus.CANCEL, BigDecimal.ZERO);
            assertThat(d.getPaymentAmount()).isEqualTo(10_000L);
            assertThat(d.getRefundAmount()).isEqualTo(8_000L);
            assertThat(d.getCancelFee()).isEqualTo(2_000L);
            // 위약금(cancelFee)은 환불로 나간 돈이 아니라 창작자 정산에 남으므로 최종정산금액에서 다시 빼지 않는다.
            assertThat(d.getFinalSettlementAmount()).isEqualTo(2_000L);
        }
    }

    @Nested
    @DisplayName("최종정산금액 (finalSettlementAmount)")
    class FinalSettlementAmount {

        @Test
        @DisplayName("SUCCESS 건 → 최종정산금액 = paymentAmount(환불·수수료 없음)")
        void successOrder_settlementEqualsPaymentAmount() {
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 10_000L, 0L, 0L, ANY_ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            assertThat(d.getFinalSettlementAmount()).isEqualTo(10_000L);
        }

        @Test
        @DisplayName("전액 취소 건 → 최종정산금액 = (결제금액 - 환불금액) - 멀티켓수수료 = 0 (수수료 0% 기준)")
        void fullyCancelled_settlementIsZero() {
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 0L, 10_000L, 0L, ANY_ORDER_DATE, TicketOrderStatus.CANCEL, BigDecimal.ZERO);
            assertThat(d.getPaymentAmount()).isEqualTo(10_000L);
            assertThat(d.getRefundAmount()).isEqualTo(10_000L);
            assertThat(d.getCancelFee()).isEqualTo(0L);
            assertThat(d.getPlatformFee()).isEqualTo(0L);
            assertThat(d.getFinalSettlementAmount()).isEqualTo(0L);
        }

        @Test
        @DisplayName("수수료율 6.5%는 정산 대상 금액(paidAmount)에만 적용되어 최종정산금액이 줄어든다")
        void feeRate_appliesToPaidAmountOnly() {
            // 부분 환불로 정산 대상 금액(paidAmount)이 2_000원 남은 상태에서 수수료 6.5% → 130원 차감
            // (이미 환불된 8_000원에는 수수료를 적용하지 않는다 — 고객에게 돌아간 돈이라 뗄 대상이 아니다)
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 2_000L, 8_000L, 0L, ANY_ORDER_DATE, TicketOrderStatus.CANCEL, new BigDecimal("6.5"));
            assertThat(d.getFeeRate()).isEqualByComparingTo("6.5");
            assertThat(d.getPlatformFee()).isEqualTo(130L);
            assertThat(d.getFinalSettlementAmount()).isEqualTo(1_870L); // 2_000 - 130
        }

        @Test
        @DisplayName("단일 수수료율 6.5%만 차감되고 PG 수수료는 항상 0이다 (실제 Settlement 계산과 동일한 공식)")
        void singleFeeRate_pgFeeAlwaysZero() {
            // paidAmount(=10_000) × 6.5% = 650원 차감.
            CreatorReservationDto d = new CreatorReservationDto(
                    "pk-1", "a@b.com", "010-1234-5678",
                    ANY_DATE, 2L, 10_000L, 0L, 0L, ANY_ORDER_DATE, TicketOrderStatus.SUCCESS, new BigDecimal("6.5"));
            assertThat(d.getPlatformFee()).isEqualTo(650L);
            assertThat(d.getPgFee()).isEqualTo(0L);
            assertThat(d.getFinalSettlementAmount()).isEqualTo(9_350L); // 10_000 - 650
        }
    }
}

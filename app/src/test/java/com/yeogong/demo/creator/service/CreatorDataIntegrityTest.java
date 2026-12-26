package com.yeogong.demo.creator.service;

import com.yeogong.demo.creator.dto.CreatorReservationDto;
import com.yeogong.demo.creator.dto.ReservationOrderAggDto;
import com.yeogong.demo.creator.dto.ReservationSessionSummaryDto;
import com.yeogong.demo.creator.dto.ReservationSummaryDto;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Creator 정산 데이터 정합성")
class CreatorDataIntegrityTest {

    private static final LocalDateTime ENABLE_DATE = LocalDateTime.of(2025, 6, 15, 19, 0);
    private static final LocalDateTime ORDER_DATE  = LocalDateTime.of(2025, 6, 1, 12, 0);

    /** 실제 쿼리는 회차(enableDate)당 paidAmount/cancelAmount가 이미 합산된 행 1개를 반환한다. */
    private ReservationOrderAggDto agg(Long paidAmount, Long cancelAmount) {
        return new ReservationOrderAggDto(ENABLE_DATE, paidAmount, cancelAmount, 0L, BigDecimal.ZERO);
    }

    /** paidAmount/cancelAmount는 이미 Order에 확정 기록된 값이라고 가정한다. */
    private CreatorReservationDto row(String paymentId, String email, String phone,
                                     Long paidAmount, Long cancelAmount,
                                     TicketOrderStatus status) {
        return new CreatorReservationDto(paymentId, email, phone, ENABLE_DATE, 1L,
                paidAmount, cancelAmount, 0L, ORDER_DATE, status, BigDecimal.ZERO);
    }

    // ════════════════════════════════════════════════════════════════════
    //  ReservationSummaryDto 집계 계산 정합성
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("ReservationSummaryDto — 집계 계산")
    class ReservationSummaryTests {

        private ReservationSessionSummaryDto onlySession(ReservationSummaryDto dto) {
            assertThat(dto.getSession()).isNotNull();
            return dto.getSession();
        }

        @Test
        @DisplayName("빈 주문 목록: session은 null")
        void emptyOrders_noSessions() {
            ReservationSummaryDto dto = ReservationSummaryDto.from("테스트 공연", List.of());

            assertThat(dto.getPerformanceTitle()).isEqualTo("테스트 공연");
            assertThat(dto.getSession()).isNull();
        }

        @Test
        @DisplayName("SUCCESS만: 총결제 = paidAmount, 최종정산 = paidAmount")
        void singleSuccessOrder_noDiscount() {
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연A",
                    List.of(agg(30_000L, 0L))));

            assertThat(session.getTotalPaymentAmount()).isEqualTo(30_000L);
            assertThat(session.getTotalRefundAmount()).isEqualTo(0L);
            assertThat(session.getTotalPlatformFee()).isEqualTo(0L);
            assertThat(session.getFinalSettlementAmount()).isEqualTo(30_000L);
        }

        @Test
        @DisplayName("CANCEL만(전액환불): paidAmount=0이므로 결제·정산 모두 0, 환불금액만 표시된다")
        void singleCancelOrder_noDiscount() {
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연B",
                    List.of(agg(0L, 20_000L))));

            assertThat(session.getTotalPaymentAmount()).isEqualTo(0L);
            assertThat(session.getTotalRefundAmount()).isEqualTo(20_000L);
            assertThat(session.getTotalPlatformFee()).isEqualTo(0L);
            // 전액환불이라 paidAmount(=정산 대상 금액)가 0 — 환불된 20_000원은 이미 고객에게 돌아갔을 뿐,
            // 정산액에서 또 빼는 대상이 아니다(정산액은 항상 paidAmount 기준).
            assertThat(session.getFinalSettlementAmount()).isEqualTo(0L);
        }

        @Test
        @DisplayName("SUCCESS + CANCEL 혼합(DB에서 이미 합산된 한 행): 결제는 paidAmount, 환불은 cancelAmount")
        void mixedSuccessAndCancel_correctAggregation() {
            // 같은 회차에서 SUCCESS 주문 합계 50000, CANCEL 환불 합계 15000이 DB에서 이미 한 행으로 합산돼 온다고 가정.
            // 정산액은 paidAmount 그대로다 — 이미 환불분이 빠진 정산 대상 금액이라 totalRefund를 또 빼지 않는다.
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연C",
                    List.of(agg(50_000L, 15_000L))));

            assertThat(session.getTotalPaymentAmount()).isEqualTo(50_000L);
            assertThat(session.getTotalRefundAmount()).isEqualTo(15_000L);
            assertThat(session.getTotalPlatformFee()).isEqualTo(0L);
            assertThat(session.getFinalSettlementAmount()).isEqualTo(50_000L);
        }

        @Test
        @DisplayName("SUCCESS — order.paidAmount(할인 반영 후 확정 금액)가 그대로 결제금액으로 집계된다")
        void discountAlreadyAppliedInPaidAmount_success() {
            // FIXED 5000 할인이 적용된 주문의 실제 paidAmount(원가 50000 - 5000)라고 가정
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연D",
                    List.of(agg(45_000L, 0L))));

            assertThat(session.getTotalPaymentAmount()).isEqualTo(45_000L);
            assertThat(session.getFinalSettlementAmount()).isEqualTo(45_000L);
        }

        @Test
        @DisplayName("CANCEL — order.cancelAmount(할인 반영 후 환불된 금액)가 그대로 환불금액으로 집계된다")
        void discountAlreadyAppliedInPaidAmount_cancel() {
            // FIXED 3000 할인이 적용된 주문의 실제 환불액(원가 20000 - 3000 = 17000 전액환불)이라고 가정
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연F",
                    List.of(agg(0L, 17_000L))));

            assertThat(session.getTotalPaymentAmount()).isEqualTo(0L);
            assertThat(session.getTotalRefundAmount()).isEqualTo(17_000L);
            assertThat(session.getFinalSettlementAmount()).isEqualTo(0L); // 전액환불 → paidAmount 0 = 정산액 0
        }

        @Test
        @DisplayName("세션의 enableDate는 해당 회차의 공연 날짜를 사용한다")
        void enableDate_fromSession() {
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연G",
                    List.of(agg(10_000L, 0L))));

            assertThat(session.getEnableDate()).isEqualTo(ENABLE_DATE);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  ReservationCsvWriter 직렬화 정합성
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("ReservationCsvWriter — CSV 직렬화")
    class ReservationCsvWriterTests {

        /** BOM을 제거한 문자열로 변환 */
        private String csvString(List<CreatorReservationDto> rows) {
            byte[] bytes = ReservationCsvWriter.write(rows);
            String raw = new String(bytes, StandardCharsets.UTF_8);
            return raw.startsWith("﻿") ? raw.substring(1) : raw;
        }

        /** rowIndex=0 → 헤더, 1 → 첫 번째 데이터 행 */
        private String[] cols(String csv, int rowIndex) {
            return csv.split("\r\n")[rowIndex].split(",", -1);
        }

        @Test
        @DisplayName("빈 목록: UTF-8 BOM + 헤더 행만 출력")
        void emptyList_bomPlusHeaderOnly() {
            byte[] bytes = ReservationCsvWriter.write(List.of());
            String raw = new String(bytes, StandardCharsets.UTF_8);

            assertThat(raw).startsWith("﻿");
            String[] lines = raw.substring(1).split("\r\n");
            assertThat(lines).hasSize(1);
            assertThat(lines[0]).startsWith("NO,결제상태");
        }

        @Test
        @DisplayName("헤더 컬럼 수는 16개(15개 쉼표) — 입점사·주문상품 컬럼은 ticketDateId로 이미 특정되어 제거됨, " +
                "수수료 컬럼은 수수료율·수수료 두 칸, 마지막은 할인명")
        void header_has16Columns() {
            String csv = csvString(List.of());
            String[] headerCols = cols(csv, 0);

            assertThat(headerCols).hasSize(16);
            assertThat(headerCols[15]).isEqualTo("할인명");
        }

        @Test
        @DisplayName("SUCCESS 1행: 각 컬럼이 정확한 위치에 올바른 값을 가진다")
        void singleSuccessRow_allColumnsCorrect() {
            // paymentAmount = paidAmount(취소 없음), 환불·수수료는 0
            CreatorReservationDto r = row("pk-1001", "user@test.com", "01012345678",
                    30_000L, 0L, TicketOrderStatus.SUCCESS);
            String csv = csvString(List.of(r));
            String[] c = cols(csv, 1);

            assertThat(c[0]).isEqualTo("1");                // NO(순번)
            assertThat(c[1]).isEqualTo("결제완료");           // 결제상태
            assertThat(c[2]).isEqualTo("pk-1001");          // 예매번호(paymentId)
            assertThat(c[3]).isEqualTo("user@test.com");    // 이메일
            assertThat(c[4]).isEqualTo("***-****-5678");    // 전화번호
            assertThat(c[7]).isEqualTo("1");                // 수량
            assertThat(c[8]).isEqualTo("0");                // 할인가 — 주문에 저장된 discountAmount(row()는 0 전달)
            assertThat(c[9]).isEqualTo("30000");            // 결제금액
            assertThat(c[10]).isEqualTo("0");               // 환불금액
            assertThat(c[11]).isEqualTo("0");               // 취소수수료
            assertThat(c[12]).isEqualTo("0%");              // 수수료율
            assertThat(c[13]).isEqualTo("0");               // 수수료
            assertThat(c[14]).isEqualTo("30000");           // 최종정산금액
        }

        @Test
        @DisplayName("전화번호 마스킹: 뒤 4자리만 노출")
        void phoneMasking_lastFourDigitsRetained() {
            CreatorReservationDto r = row("pk-1", "a@b.com", "010-9876-5432",
                    1_000L, 0L, TicketOrderStatus.SUCCESS);

            assertThat(cols(csvString(List.of(r)), 1)[4]).isEqualTo("***-****-5432");
        }

        @Test
        @DisplayName("CANCEL 행: 결제금액은 paidAmount+cancelAmount로 복원되고, 환불금액=cancelAmount, " +
                "최종정산금액=결제금액-환불금액-수수료")
        void cancelOrder_amountsReflected() {
            // 전액환불(paidAmount=0, cancelAmount=18000) → 결제금액=0+18000=18000, 최종정산금액=18000-18000-0-0=0
            CreatorReservationDto r = row("pk-2", "b@c.com", "01099998888",
                    0L, 18_000L, TicketOrderStatus.CANCEL);
            String[] c = cols(csvString(List.of(r)), 1);

            assertThat(c[1]).isEqualTo("결제취소");  // 결제상태
            assertThat(c[8]).isEqualTo("0");        // 할인가 — 주문에 저장된 discountAmount(row()는 0 전달)
            assertThat(c[9]).isEqualTo("18000");    // 결제금액
            assertThat(c[10]).isEqualTo("18000");   // 환불금액
            assertThat(c[11]).isEqualTo("0");       // 취소수수료
            assertThat(c[12]).isEqualTo("0%");      // 수수료율
            assertThat(c[13]).isEqualTo("0");       // 수수료
            assertThat(c[14]).isEqualTo("0");       // 최종정산금액
        }

        @Test
        @DisplayName("이메일에 쉼표 포함 시 RFC 4180 따옴표 이스케이프 처리")
        void emailWithComma_escapedPerRfc4180() {
            CreatorReservationDto r = row("pk-4", "user,name@test.com", "01012341234",
                    5_000L, 0L, TicketOrderStatus.SUCCESS);
            byte[] bytes = ReservationCsvWriter.write(List.of(r));
            String raw = new String(bytes, StandardCharsets.UTF_8).substring(1); // BOM 제거
            String dataLine = raw.split("\r\n")[1];

            assertThat(dataLine).contains("\"user,name@test.com\"");
        }

        @Test
        @DisplayName("다중 행: 행 수 = 헤더(1) + 데이터 수")
        void multipleRows_correctLineCount() {
            List<CreatorReservationDto> rows = List.of(
                    row("pk-1", "a@a.com", "01011111111", 10_000L, 0L, TicketOrderStatus.SUCCESS),
                    row("pk-2", "b@b.com", "01022222222", 0L, 20_000L, TicketOrderStatus.CANCEL),
                    row("pk-3", "c@c.com", "01033333333", 30_000L, 0L, TicketOrderStatus.SUCCESS)
            );
            String csv = csvString(rows);
            String[] lines = csv.split("\r\n");

            assertThat(lines).hasSize(4); // 헤더 1 + 데이터 3
        }
    }
}

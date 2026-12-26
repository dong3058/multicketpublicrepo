package com.yeogong.demo.creator.service;

import com.yeogong.demo.creator.dto.CreatorReservationDto;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReservationCsvWriterTest {

    private static final LocalDateTime PERF_DATE  = LocalDateTime.of(2025, 8, 1, 19, 0);
    private static final LocalDateTime ORDER_DATE = LocalDateTime.of(2025, 7, 1, 10, 30);

    private CreatorReservationDto dto(String paymentId, TicketOrderStatus status) {
        return new CreatorReservationDto(paymentId, "user@test.com", "010-1234-5678",
                PERF_DATE, 2L, 20_000L, 0L, 0L, ORDER_DATE, status, BigDecimal.ZERO);
    }

    private String csv(List<CreatorReservationDto> list) {
        return new String(ReservationCsvWriter.write(list), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("머리글 + 묶음별 행 쓰기를 이어 붙이면 한 번에 쓴 CSV와 같다(NO가 묶음 사이에서 이어진다)")
    void chunkedWrite_matchesSingleWrite() throws Exception {
        List<CreatorReservationDto> rows = List.of(
                dto("pay-1", TicketOrderStatus.SUCCESS), dto("pay-2", TicketOrderStatus.CANCEL),
                dto("pay-3", TicketOrderStatus.SUCCESS));
        StringBuilder chunked = new StringBuilder();

        ReservationCsvWriter.writeHeader(chunked);
        int next = ReservationCsvWriter.writeRows(chunked, rows.subList(0, 2), 1);
        next = ReservationCsvWriter.writeRows(chunked, rows.subList(2, 3), next);

        assertThat(next).isEqualTo(4);
        assertThat(chunked.toString()).isEqualTo(csv(rows));
    }

    @Nested
    @DisplayName("UTF-8 BOM 및 헤더")
    class BomAndHeader {

        @Test
        @DisplayName("파일 첫 바이트가 UTF-8 BOM(EF BB BF)이다")
        void firstBytes_areUtf8Bom() {
            byte[] bytes = ReservationCsvWriter.write(List.of());
            assertThat(bytes[0] & 0xFF).isEqualTo(0xEF);
            assertThat(bytes[1] & 0xFF).isEqualTo(0xBB);
            assertThat(bytes[2] & 0xFF).isEqualTo(0xBF);
        }

        @Test
        @DisplayName("첫 번째 줄이 헤더 행이다")
        void firstLine_isHeader() {
            String content = csv(List.of());
            String header = content.lines().findFirst().orElse("");
            assertThat(header).contains("NO", "결제상태", "예매번호", "이메일", "전화번호",
                    "주문일", "선택옵션", "수량",
                    "할인가", "결제금액", "환불금액", "취소수수료", "수수료율", "수수료", "최종정산금액", "할인명");
        }

        @Test
        @DisplayName("빈 목록 → 헤더만 포함된다")
        void emptyList_headerOnly() {
            String content = csv(List.of());
            long lineCount = content.lines().filter(l -> !l.isBlank()).count();
            assertThat(lineCount).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("데이터 행")
    class DataRows {

        @Test
        @DisplayName("목록 크기만큼 데이터 행이 생성된다")
        void rowCount_matchesListSize() {
            String content = csv(List.of(
                    dto("pk-1", TicketOrderStatus.SUCCESS),
                    dto("pk-2", TicketOrderStatus.CANCEL)
            ));
            long dataLines = content.lines().filter(l -> !l.isBlank()).count() - 1; // 헤더 제외
            assertThat(dataLines).isEqualTo(2);
        }

        @Test
        @DisplayName("NO(순번)는 1부터 시작해 행마다 증가한다")
        void rowNumber_startsAtOneAndIncrements() {
            String content = csv(List.of(
                    dto("pk-1", TicketOrderStatus.SUCCESS),
                    dto("pk-2", TicketOrderStatus.SUCCESS)
            ));
            List<String> lines = content.lines().skip(1).toList();
            assertThat(lines.get(0)).startsWith("1,");
            assertThat(lines.get(1)).startsWith("2,");
        }

        @Test
        @DisplayName("SUCCESS 행: 결제상태 한글 라벨·이메일·예매번호·결제금액이 올바르게 포함된다")
        void successRow_containsCorrectFields() {
            String content = csv(List.of(dto("pk-42", TicketOrderStatus.SUCCESS)));
            String dataLine = content.lines().skip(1).findFirst().orElse("");
            assertThat(dataLine).contains("결제완료");
            assertThat(dataLine).contains("pk-42");
            assertThat(dataLine).contains("user@test.com");
            assertThat(dataLine).contains("20000"); // paymentAmount = paidAmount(취소 없음)
        }

        @Test
        @DisplayName("CANCEL 행: 결제상태가 '결제취소'로 표시되고 환불금액·최종정산금액이 포함된다")
        void cancelRow_containsCancelFields() {
            CreatorReservationDto cancelDto = new CreatorReservationDto(
                    "pk-10", "buyer@test.com", "010-9999-0000",
                    PERF_DATE, 1L, 0L, 15_000L, 0L, ORDER_DATE, TicketOrderStatus.CANCEL, BigDecimal.ZERO);
            String content = csv(List.of(cancelDto));
            String dataLine = content.lines().skip(1).findFirst().orElse("");
            assertThat(dataLine).contains("결제취소");
            // 결제금액(paymentAmount=paidAmount+cancelAmount=0+15000=15000), 환불금액=15000, 최종정산금액=0
            assertThat(dataLine).contains("15000");
        }

        @Test
        @DisplayName("수수료율 6.5%가 수수료율 컬럼에 \"6.5%\"로, 수수료가 수수료 컬럼에 출력되고 최종정산금액에서 차감된다")
        void feeRate_reflectedInColumnsAndFinalSettlement() {
            // paidAmount=10_000 × 6.5% = 650 → 최종정산금액 9_350
            CreatorReservationDto dto = new CreatorReservationDto(
                    "pk-20", "fee@test.com", "010-1111-2222",
                    PERF_DATE, 1L, 10_000L, 0L, 0L, ORDER_DATE, TicketOrderStatus.SUCCESS, new BigDecimal("6.5"));
            String content = csv(List.of(dto));
            String dataLine = content.lines().skip(1).findFirst().orElse("");
            String[] cols = dataLine.split(",", -1);

            assertThat(dto.getFinalSettlementAmount()).isEqualTo(9_350L);
            assertThat(cols[12]).isEqualTo("6.5%");  // 수수료율 컬럼
            assertThat(cols[13]).isEqualTo("650");   // 수수료 컬럼
            assertThat(cols[14]).isEqualTo("9350");  // 최종정산금액 컬럼
        }

        @Test
        @DisplayName("할인가 컬럼은 결제금액과 별개로 실제 할인 금액을 출력한다 (이전엔 결제금액이 중복 출력되던 버그)")
        void discountColumn_showsActualDiscountAmount_notDuplicatedPaymentAmount() {
            CreatorReservationDto dto = new CreatorReservationDto(
                    "pk-30", "discount@test.com", "010-3333-4444",
                    PERF_DATE, 1L, 8_000L, 0L, 2_000L, ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            String content = csv(List.of(dto));
            String dataLine = content.lines().skip(1).findFirst().orElse("");
            String[] cols = dataLine.split(",", -1);

            assertThat(cols[8]).isEqualTo("2000");  // 할인가 컬럼 — 결제금액(8000)과 달라야 한다
            assertThat(cols[9]).isEqualTo("8000");  // 결제금액 컬럼
        }

        @Test
        @DisplayName("할인명 컬럼은 최종정산금액 다음 마지막 칸에 할인별 수량을 출력하고, 할인이 없는 행은 공란이다")
        void discountSummaryColumn_isLastAndBlankWithoutDiscount() {
            CreatorReservationDto discounted = dto("pk-40", TicketOrderStatus.SUCCESS);
            discounted.assignDiscountSummary("국가유공자2 / 학생1");
            CreatorReservationDto plain = dto("pk-41", TicketOrderStatus.SUCCESS);
            List<String> lines = csv(List.of(discounted, plain)).lines().skip(1).toList();

            String[] discountedCols = lines.get(0).split(",", -1);
            String[] plainCols = lines.get(1).split(",", -1);
            assertThat(discountedCols).hasSize(16);
            assertThat(discountedCols[14]).isEqualTo("20000");
            assertThat(discountedCols[15]).isEqualTo("국가유공자2 / 학생1");
            assertThat(plainCols).hasSize(16);
            assertThat(plainCols[15]).isEmpty();
        }
    }

    @Nested
    @DisplayName("CSV 이스케이프")
    class CsvEscaping {

        @Test
        @DisplayName("이메일에 쉼표가 포함되면 쌍따옴표로 감싸진다")
        void valueWithComma_isQuoted() {
            CreatorReservationDto commaDto = new CreatorReservationDto(
                    "pk-1", "a,b@test.com", "010-1234-5678",
                    PERF_DATE, 1L, 10_000L, 0L, 0L, ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            String content = csv(List.of(commaDto));
            assertThat(content).contains("\"a,b@test.com\"");
        }

        @Test
        @DisplayName("쌍따옴표가 포함된 값은 두 개로 이스케이프된다")
        void valueWithQuote_isDoubleQuoted() {
            CreatorReservationDto quoteDto = new CreatorReservationDto(
                    "pk-1", "say\"hi\"@test.com", "010-1234-5678",
                    PERF_DATE, 1L, 10_000L, 0L, 0L, ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            String content = csv(List.of(quoteDto));
            assertThat(content).contains("\"say\"\"hi\"\"@test.com\"");
        }

        @Test
        @DisplayName("할인명에 쉼표·쌍따옴표가 있어도 한 칸으로 이스케이프된다")
        void discountSummaryWithCommaAndQuote_isEscaped() {
            CreatorReservationDto dto = dto("pk-1", TicketOrderStatus.SUCCESS);
            dto.assignDiscountSummary("청소년, \"학생\"2");
            String dataLine = csv(List.of(dto)).lines().skip(1).findFirst().orElse("");
            assertThat(dataLine).endsWith(",\"청소년, \"\"학생\"\"2\"");
        }

        @Test
        @DisplayName("전화번호가 null이면 마스킹 결과도 '****'로 출력된다")
        void nullPhone_outputsFourStars() {
            CreatorReservationDto nullDto = new CreatorReservationDto(
                    "pk-1", "x@test.com", null,
                    PERF_DATE, 1L, 10_000L, 0L, 0L, ORDER_DATE, TicketOrderStatus.SUCCESS, BigDecimal.ZERO);
            String content = csv(List.of(nullDto));
            assertThat(content).contains("****");
        }
    }
}

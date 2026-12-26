package com.yeogong.demo.creator.service;

import java.io.UncheckedIOException;
import java.io.IOException;
import com.yeogong.demo.creator.dto.CreatorReservationDto;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

class ReservationCsvWriter {

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final String HEADER =
            "NO,결제상태,예매번호,이메일,전화번호,주문일,선택옵션,수량," +
            "할인가,결제금액,환불금액,취소수수료,수수료율,수수료,최종정산금액,할인명";

    static byte[] write(List<CreatorReservationDto> reservations) {
        StringBuilder sb = new StringBuilder();
        try {
            writeHeader(sb);
            writeRows(sb, reservations, 1);
        } catch (IOException e) {
            throw new UncheckedIOException(e); // StringBuilder는 IOException을 던지지 않는다
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** BOM과 머리글 줄을 쓴다. 이어서 {@link #writeRows}로 행을 묶음 단위로 붙여 쓴다(CSV 스트리밍 반출). */
    static void writeHeader(Appendable out) throws IOException {
        // UTF-8 BOM — Excel에서 한글이 깨지지 않도록
        out.append('\uFEFF');
        out.append(HEADER).append("\r\n");
    }

    /** 행을 쓰고 다음 NO 값을 돌려준다 — 묶음마다 이어 부르면 NO가 끊기지 않는다. */
    static int writeRows(Appendable out, List<CreatorReservationDto> reservations, int startNo) throws IOException {
        int no = startNo;
        for (CreatorReservationDto r : reservations) {
            out.append(String.valueOf(no++)).append(',')
               .append(r.getTicketOrderStatus() != null ? r.getTicketOrderStatus().getKoreanName() : "").append(',')
               .append(escape(r.getPaymentId())).append(',')
               .append(escape(r.getEmail())).append(',')
               .append(escape(r.getMaskedPhone())).append(',')
               .append(fmt(r.getOrderCreatedDate())).append(',')
               .append(fmt(r.getEnableDate())).append(',')
               .append(String.valueOf(r.getTotalTicketCount())).append(',')
               .append(String.valueOf(r.getDiscountAmount())).append(',')
               .append(String.valueOf(r.getPaymentAmount())).append(',')
               .append(String.valueOf(r.getRefundAmount())).append(',')
               .append(String.valueOf(r.getCancelFee())).append(',')
               .append(feeRate(r)).append(',')
               .append(String.valueOf(r.getPlatformFee())).append(',')
               .append(String.valueOf(r.getFinalSettlementAmount())).append(',')
               .append(escape(r.getDiscountSummary()))
               .append("\r\n");
        }
        return no;
    }

    /** 수수료율을 "6.5%" 형태로 표시한다. */
    private static String feeRate(CreatorReservationDto r) {
        return r.getFeeRate() != null ? r.getFeeRate().stripTrailingZeros().toPlainString() + "%" : "";
    }

    private static String fmt(LocalDateTime dt) {
        return dt != null ? dt.format(DT_FMT) : "";
    }

    /** 쉼표·쌍따옴표·개행이 포함된 값을 RFC 4180 규칙으로 이스케이프합니다. */
    private static String escape(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }
}

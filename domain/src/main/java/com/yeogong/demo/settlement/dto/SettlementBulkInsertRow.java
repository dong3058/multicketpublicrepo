package com.yeogong.demo.settlement.dto;


import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** {@code SettlementJdbcRepository#bulkInsert}에 넘기는 한 행 — settlement 테이블 컬럼과 1:1로 대응한다. */
public record SettlementBulkInsertRow(
        Long performanceId,
        Long ticketDateId,
        LocalDateTime enableDate,
        Long creatorId,
        Long settlementAmount,
        LocalDate settlementDate,
        Long totalSuccessAmount,
        Long totalCancelAmount,
        BigDecimal feeRate,
        Long finalAmount
) {
}

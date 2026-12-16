package com.yeogong.demo.settlement.dto;

import com.yeogong.demo.settlement.Settlement;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Schema(description = "정산 내역 항목 — 회차(공연일자+시간) 하나에 대응하는 정산 1건")
public class SettlementItemDto {

    @Schema(description = "정산 ID")
    private final Long settlementId;

    // task.md(추가 지시 3번) — 목록 화면(CreatorSettlementListDto)에는 이미 있었는데 이 단건 조회
    // DTO에는 빠져 있었다. 프런트가 이 응답만으로 공연 상세로 이동할 수 있도록 추가.
    @Schema(description = "정산 대상 공연 ID")
    private final Long performanceId;

    @Schema(description = "정산 예정일")
    private final LocalDate settlementDate;

    @Schema(description = "공연명")
    private final String performanceTitle;

    @Schema(description = "공연장명")
    private final String venueName;

    @Schema(description = "공연일자+시간(회차) — 정산 대상 회차 하나의 공연 시각")
    private final LocalDateTime roundDateTime;

    // task.md(추가 지시 3번) — roundDateTime은 "정산 대상 회차"의 시각인 반면, 이 필드는 공연 자체의
    // 개막일(Performance.start_date)이다. 오픈런처럼 회차가 여러 달에 걸쳐 계속 생기는 공연은 둘이
    // 다를 수 있어 별도로 내려준다.
    @Schema(description = "공연 시작일 — 공연 자체의 개막일(회차와 무관)")
    private final LocalDateTime performanceStartDate;

    @Schema(description = "총 판매금액")
    private final Long totalSalesAmount;

    @Schema(description = "수수료")
    private final Long feeAmount;

    @Schema(description = "최종 정산 금액")
    private final Long finalAmount;

    private SettlementItemDto(Long settlementId, Long performanceId, LocalDate settlementDate, String performanceTitle,
                               String venueName, LocalDateTime roundDateTime, LocalDateTime performanceStartDate,
                               Long totalSalesAmount, Long feeAmount, Long finalAmount) {
        this.settlementId = settlementId;
        this.performanceId = performanceId;
        this.settlementDate = settlementDate;
        this.performanceTitle = performanceTitle;
        this.venueName = venueName;
        this.roundDateTime = roundDateTime;
        this.performanceStartDate = performanceStartDate;
        this.totalSalesAmount = totalSalesAmount;
        this.feeAmount = feeAmount;
        this.finalAmount = finalAmount;
    }

    public static SettlementItemDto from(Settlement settlement) {
        return new SettlementItemDto(
                settlement.getId(),
                settlement.getPerformance().getId(),
                settlement.getSettlementDate(),
                settlement.getPerformance().getTitle(),
                settlement.getPerformance().getVenue_name(),
                settlement.getEnableDate(),
                settlement.getPerformance().getStart_date(),
                settlement.getMemo().getTotalSuccessAmount(),
                settlement.getMemo().getFeeAmount(),
                settlement.getMemo().getFinalAmount());
    }
}

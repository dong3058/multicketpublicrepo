package com.yeogong.demo.settlement.dto;

import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * task.md 2번 — 창작자용 정산 목록 항목. 관리자용 {@link SettlementListDto}는 정산 대상 창작자가
 * 누구인지(creatorId/creatorNickName)가 핵심 정보라 그 필드를 담지만, 이 화면은 항상 로그인한
 * 창작자 본인의 정산만 보여주므로 그 필드는 불필요하다 — 대신 {@link SettlementItemDto}(공연 단건
 * 정산 조회)처럼 실제 금액(총 판매금액/수수료/최종 정산금액)을 담아, 목록만으로 얼마씩 정산받는지
 * 바로 확인할 수 있게 한다.
 */
@Getter
@Schema(description = "정산 목록 항목 (창작자)")
public class CreatorSettlementListDto {

    @Schema(description = "정산 ID")
    private final Long settlementId;

    @Schema(description = "정산 대상 공연 ID")
    private final Long performanceId;

    @Schema(description = "정산 대상 공연 제목")
    private final String performanceTitle;

    @Schema(description = "공연 포스터 이미지 URL")
    private final String posterUrl;

    @Schema(description = "공연장명")
    private final String venueName;

    @Schema(description = "정산 대상 회차의 관람일자+시간 — 예매(주문)한 날짜가 아니라 관객이 실제로 " +
            "관람하는 회차 일시다")
    private final LocalDateTime roundDateTime;

    @Schema(description = "정산 예정일")
    private final LocalDate settlementDate;

    @Schema(description = "총 판매금액")
    private final Long totalSalesAmount;

    @Schema(description = "수수료")
    private final Long feeAmount;

    @Schema(description = "최종 정산 금액")
    private final Long finalAmount;

    @Schema(description = "정산 처리 상태 — PENDING(지급요청 전)/PROCESSING(지급요청 진행중)/REQUESTED(성공 — 이니시스 지급요청 접수)/FAILED(실패 — 이니시스 확인요망)")
    private final SettlementStatus status;

    // task.md(6-4 리뷰 반영) — "생성일시"라는 이름과 그 옆의 roundDateTime(관람일)이 나란히 있으면
    // "예매일"로 오해되기 쉬웠다 — 이 값은 예매(주문) 시각도 관람일도 아니라, 정산 배치가 이 정산
    // row 자체를 만든 시각이다(시즌 마지막 회차가 지난 뒤 첫 자정 배치 — docs/SETTLEMENT_FLOW.md).
    @Schema(description = "이 정산 row가 생성된 시각 — 예매일도 관람일(회차)도 아니라 정산 배치가 " +
            "이 정산 건 자체를 생성한 시각이다")
    private final LocalDateTime settlementCreatedAt;

    private CreatorSettlementListDto(Settlement settlement) {
        this.settlementId = settlement.getId();
        this.performanceId = settlement.getPerformance().getId();
        this.performanceTitle = settlement.getPerformance().getTitle();
        this.posterUrl = settlement.getPerformance().getPosterUrl();
        this.venueName = settlement.getPerformance().getVenue_name();
        this.roundDateTime = settlement.getEnableDate();
        this.settlementDate = settlement.getSettlementDate();
        this.totalSalesAmount = settlement.getMemo().getTotalSuccessAmount();
        this.feeAmount = settlement.getMemo().getFeeAmount();
        this.finalAmount = settlement.getMemo().getFinalAmount();
        this.status = settlement.getStatus();
        this.settlementCreatedAt = settlement.getCreateDate();
    }

    public static CreatorSettlementListDto from(Settlement settlement) {
        return new CreatorSettlementListDto(settlement);
    }
}

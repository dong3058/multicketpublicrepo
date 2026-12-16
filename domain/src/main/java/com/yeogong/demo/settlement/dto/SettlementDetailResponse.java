package com.yeogong.demo.settlement.dto;

import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Schema(description = "정산 상세 조회 응답 (관리자) — 정산 근거(SettlementMemo)를 포함한 모든 데이터를 담는다")
public class SettlementDetailResponse {

    @Schema(description = "정산 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;

    @Schema(description = "정산 대상 공연 ID")
    private final Long performanceId;
    @Schema(description = "정산 대상 공연 제목")
    private final String performanceTitle;
    @Schema(description = "공연장명")
    private final String venueName;

    @Schema(description = "정산 대상 회차 — 생성 시점의 enableDate 스냅샷")
    private final LocalDateTime enableDate;

    @Schema(description = "정산 대상 회원(창작자) ID")
    private final Long creatorId;
    @Schema(description = "정산 대상 회원(창작자) 닉네임. 탈퇴로 회원 정보가 삭제된 경우 \"탈퇴한 회원\"")
    private final String creatorNickName;
    @Schema(description = "정산 대상 회원(창작자) 이메일. 탈퇴로 회원 정보가 삭제된 경우 null")
    private final String creatorEmail;
    @Schema(description = "정산 대상 창작자가 탈퇴했는지. 탈퇴해도 KG이니시스 파트너는 남겨두므로 PG 지급요청은 그대로 할 수 있다. " +
            "true면 남은 정산 지급을 끝낸 뒤 이니시스 관리자 화면에서 파트너를 직접 삭제해야 한다")
    private final boolean creatorWithdrawn;

    @Schema(description = "최종 정산 금액")
    private final Long settlementAmount;
    @Schema(description = "정산 예정일")
    private final LocalDate settlementDate;

    @Schema(description = "총 성공 결제금액")
    private final Long totalSuccessAmount;
    @Schema(description = "총 취소금액")
    private final Long totalCancelAmount;
    @Schema(description = "정산 당시 적용된 수수료율(%) — 예: 6.5. 총 판매금액에 곱해 수수료를 계산한다", example = "6.5")
    private final BigDecimal feeRate;
    @Schema(description = "수수료 금액 — 총 판매금액 × 수수료율(원 미만 절사) (totalSuccessAmount - finalAmount)")
    private final Long feeAmount;
    @Schema(description = "최종 정산금액 (memo 기준 산출값 — settlementAmount와 동일)")
    private final Long finalAmount;

    @Schema(description = "이번 시도의 이니시스 지급요청 X-Request-ID — 지급요청·재시도를 시작할 때마다 새 값으로 채워진다. " +
            "실패해도 지우지 않으므로 이니시스 송금결과와 대조할 때 쓴다")
    private final String transferId;
    @Schema(description = "지급요청 시도 차수 — 실패 뒤 재시도할 때마다 1씩 늘어난다(첫 시도는 0)")
    private final int transferAttempt;
    @Schema(description = "이번 시도에서 이니시스에 보낸 지급일자(dtPay). 지급요청 전에는 null")
    private final LocalDate payDate;
    @Schema(description = "가장 최근 실패 사유(이니시스 거절·통신 오류, 또는 관리자 결과 정정 사유). 없으면 null")
    private final String lastTransferError;

    @Schema(description = "정산 처리 상태 — PENDING(지급요청 전)/PROCESSING(지급요청 진행중)/REQUESTED(성공 — 이니시스 지급요청 접수)/FAILED(실패 — 이니시스 확인요망). " +
            "이니시스 송금결과는 기간 단위로만 조회돼 자동으로 확인하지 않는다 — 어긋나면 결과 정정 API로 바로잡는다")
    private final SettlementStatus status;

    @Schema(description = "생성일시")
    private final LocalDateTime createDate;

    private SettlementDetailResponse(Settlement settlement) {
        this.id = settlement.getId();
        this.performanceId = settlement.getPerformance().getId();
        this.performanceTitle = settlement.getPerformance().getTitle();
        this.venueName = settlement.getPerformance().getVenue_name();
        this.enableDate = settlement.getEnableDate();
        this.creatorId = settlement.getCreator().getId();
        this.creatorNickName = MemberFallback.nickName(settlement.getCreator());
        this.creatorEmail = MemberFallback.email(settlement.getCreator());
        this.creatorWithdrawn = MemberFallback.isWithdrawn(settlement.getCreator());
        this.settlementAmount = settlement.getSettlementAmount();
        this.settlementDate = settlement.getSettlementDate();
        this.totalSuccessAmount = settlement.getMemo().getTotalSuccessAmount();
        this.totalCancelAmount = settlement.getMemo().getTotalCancelAmount();
        this.feeRate = settlement.getMemo().getFeeRate();
        this.feeAmount = settlement.getMemo().getFeeAmount();
        this.finalAmount = settlement.getMemo().getFinalAmount();
        this.transferId = settlement.getTransferId();
        this.transferAttempt = settlement.getTransferAttempt();
        this.payDate = settlement.getPayDate();
        this.lastTransferError = settlement.getLastTransferError();
        this.status = settlement.getStatus();
        this.createDate = settlement.getCreateDate();
    }

    public static SettlementDetailResponse from(Settlement settlement) {
        return new SettlementDetailResponse(settlement);
    }
}

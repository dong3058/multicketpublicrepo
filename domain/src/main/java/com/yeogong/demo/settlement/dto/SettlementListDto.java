package com.yeogong.demo.settlement.dto;

import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "정산 목록 항목 (관리자)")
public class SettlementListDto {

    @Schema(description = "정산 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;

    @Schema(description = "정산 대상 공연 ID")
    private final Long performanceId;

    @Schema(description = "정산 대상 공연 제목")
    private final String performanceTitle;

    @Schema(description = "정산 대상 회원(창작자) ID")
    private final Long creatorId;

    @Schema(description = "정산 대상 회원(창작자) 닉네임. 탈퇴로 회원 정보가 삭제된 경우 \"탈퇴한 회원\"")
    private final String creatorNickName;

    @Schema(description = "정산 처리 상태 — PENDING(지급요청 전)/PROCESSING(지급요청 진행중)/REQUESTED(성공 — 이니시스 지급요청 접수)/FAILED(실패 — 이니시스 확인요망)")
    private final SettlementStatus status;

    @Schema(description = "생성일시")
    private final LocalDateTime createDate;

    private SettlementListDto(Settlement settlement) {
        this.id = settlement.getId();
        this.performanceId = settlement.getPerformance().getId();
        this.performanceTitle = settlement.getPerformance().getTitle();
        this.creatorId = settlement.getCreator().getId();
        this.creatorNickName = MemberFallback.nickName(settlement.getCreator());
        this.status = settlement.getStatus();
        this.createDate = settlement.getCreateDate();
    }

    public static SettlementListDto from(Settlement settlement) {
        return new SettlementListDto(settlement);
    }
}

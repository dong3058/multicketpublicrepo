package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
public class AdminDashboardResponse {

    @Schema(description = "오늘 판매 건수 — 오늘 생성되어 SUCCESS 처리된 주문 수 (무료/100% 할인으로 즉시 확정된 주문 포함, 생성일 기준)")
    private final long todaySalesCount;

    @Schema(description = "오늘 매출 — 오늘 SUCCESS/CANCEL 처리된 주문의 paidAmount 합계 (CANCEL은 환불 후 남은 금액 기준이라 순매출을 나타냄)")
    private final long todayRevenue;

    @Schema(description = "현재 가입중인 관객 수 — memberType == AUDIENCE && memberStatus != DELETED (탈퇴 제외)")
    private final long activeAudienceCount;

    @Schema(description = "현재 가입중인 창작자 수 — memberType == CREATOR && memberStatus != DELETED (탈퇴 제외)")
    private final long activeCreatorCount;

    @Schema(description = "승인 대기중인 창작자 수 — memberType == CREATOR && memberStatus == PENDING")
    private final long pendingCreatorCount;

    @Schema(description = "현재 판매중인 공연 수 — 삭제되지 않은 창작자 공연(KOPIS 제외) 중 " +
            "start_date ~ end_date(마지막 시즌 종료일) 사이에 현재 시각이 포함된 것만 카운트")
    private final long onSalePerformanceCount;

    public AdminDashboardResponse(long todaySalesCount, long todayRevenue, long activeAudienceCount,
                                   long activeCreatorCount, long pendingCreatorCount, long onSalePerformanceCount) {
        this.todaySalesCount = todaySalesCount;
        this.todayRevenue = todayRevenue;
        this.activeAudienceCount = activeAudienceCount;
        this.activeCreatorCount = activeCreatorCount;
        this.pendingCreatorCount = pendingCreatorCount;
        this.onSalePerformanceCount = onSalePerformanceCount;
    }
}

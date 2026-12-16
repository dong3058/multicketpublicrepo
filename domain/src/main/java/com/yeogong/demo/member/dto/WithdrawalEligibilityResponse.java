package com.yeogong.demo.member.dto;

import com.yeogong.demo.member.domain.WithdrawalBlockReason;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@Schema(description = "탈퇴 제한(DELETE /api/member 409) 응답의 data — 막힌 사유와 탈퇴 가능일")
public record WithdrawalEligibilityResponse(
        @Schema(description = "지금 탈퇴할 수 있는지", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean withdrawable,

        @Schema(description = "탈퇴할 수 있게 되는 날짜(이 날짜 0시부터 가능). withdrawable=true면 null",
                example = "2026-10-21")
        LocalDate availableFrom,

        @Schema(description = "탈퇴가 막힌 사유 목록. withdrawable=true면 빈 목록", requiredMode = Schema.RequiredMode.REQUIRED)
        List<BlockReason> reasons
) {

    @Schema(description = "탈퇴가 막힌 사유 하나")
    public record BlockReason(
            @Schema(description = "사유 코드 — UPCOMING_TICKET(관람 예정 티켓), ON_SALE_PERFORMANCE(판매 중인 공연, 창작자), " +
                    "UPCOMING_AUDIENCE_RESERVATION(관람일이 남은 관객 예매, 창작자)",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            WithdrawalBlockReason code,

            @Schema(description = "사용자에게 그대로 보여줄 안내 문구", requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "관람 예정인 티켓이 있어 탈퇴할 수 없습니다. 2026년 10월 21일부터 탈퇴할 수 있습니다.")
            String message,

            @Schema(description = "이 사유가 풀리는 날짜", example = "2026-10-21")
            LocalDate availableFrom
    ) {
    }

    public static WithdrawalEligibilityResponse of(List<BlockReason> reasons) {
        if (reasons.isEmpty()) {
            return new WithdrawalEligibilityResponse(true, null, List.of());
        }
        // 사유가 여러 개면 전부 풀리는 날짜가 탈퇴 가능일이다 — 하나라도 날짜를 모르면 전체도 모른다.
        boolean unknown = reasons.stream().map(BlockReason::availableFrom).anyMatch(Objects::isNull);
        LocalDate availableFrom = unknown ? null : reasons.stream()
                .map(BlockReason::availableFrom)
                .max(Comparator.naturalOrder())
                .orElse(null);
        return new WithdrawalEligibilityResponse(false, availableFrom, List.copyOf(reasons));
    }
}

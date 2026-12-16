package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.performance.entity.PerformanceSeason;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Builder
@Schema(description = "공연 시즌. 최근 시즌부터 지난 시즌 순으로 함께 내려가며(지난 시즌은 읽기 전용), seasonId를 조회 API의 seasonId 파라미터로 넘기면 그 시즌 기준으로 바뀐다")
public class SeasonDto {

    @Schema(description = "시즌 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long seasonId;
    @Schema(description = "시즌 번호(1부터)", example = "1")
    private int seasonNo;
    private LocalDateTime startDate;
    private LocalDateTime endDate;
    @Schema(description = "이 시즌의 예매 가능 일자. 이 시각 이후로는 시즌 값을 바꿀 수 없다")
    private LocalDateTime ticketOpenDate;
    @Schema(description = "회차당 총 좌석 수")
    private Long amount;
    @Schema(description = "마지막 회차가 지났는지")
    private boolean ended;
    @Schema(description = "대표(현재) 시즌인지")
    private boolean current;
    private List<TicketInfoDto> ticketInfos;
    private List<DiscountDto> discounts;

    public static SeasonDto of(PerformanceSeason season, List<TicketInfoDto> ticketInfos,
                               List<DiscountDto> discounts, boolean current, LocalDateTime now) {
        return SeasonDto.builder()
                .seasonId(season.getId())
                .seasonNo(season.getSeasonNo())
                .startDate(season.getStartDate())
                .endDate(season.getEndDate())
                .ticketOpenDate(season.getTicketOpenDate())
                .amount(season.getAmount())
                .ended(season.isEnded(now))
                .current(current)
                .ticketInfos(ticketInfos)
                .discounts(discounts)
                .build();
    }
}

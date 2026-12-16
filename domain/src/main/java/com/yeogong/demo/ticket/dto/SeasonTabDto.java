package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.performance.entity.PerformanceSeason;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

@Getter
@Builder
@Schema(description = "시즌 선택 목록 항목. 최근 시즌부터 지난 시즌 순으로 내려가며, seasonId를 조회 API의 seasonId 파라미터로 넘기면 그 시즌 기준 값으로 바뀐다")
public class SeasonTabDto {

    @Schema(description = "시즌 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long seasonId;
    @Schema(description = "시즌 번호(1부터)", example = "2")
    private int seasonNo;
    private LocalDateTime startDate;
    private LocalDateTime endDate;
    private LocalDateTime ticketOpenDate;
    @Schema(description = "마지막 회차가 지났는지")
    private boolean ended;
    @Schema(description = "대표(현재) 시즌인지 — seasonId 없이 조회하면 이 시즌 기준으로 내려간다")
    private boolean current;

    public static List<SeasonTabDto> listOf(List<PerformanceSeason> seasons, PerformanceSeason current, LocalDateTime now) {
        return seasons.stream()
                .sorted(Comparator.comparingInt(PerformanceSeason::getSeasonNo).reversed())
                .map(s -> SeasonTabDto.builder()
                        .seasonId(s.getId())
                        .seasonNo(s.getSeasonNo())
                        .startDate(s.getStartDate())
                        .endDate(s.getEndDate())
                        .ticketOpenDate(s.getTicketOpenDate())
                        .ended(s.isEnded(now))
                        .current(current != null && current.getId().equals(s.getId()))
                        .build())
                .toList();
    }
}

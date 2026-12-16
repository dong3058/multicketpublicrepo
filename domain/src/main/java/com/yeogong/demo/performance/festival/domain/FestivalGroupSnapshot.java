package com.yeogong.demo.performance.festival.domain;

import com.yeogong.demo.performance.festival.dto.FestivalPerformanceRow;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 묶음에 속한 공연들로 계산한 카드 값. 카드명은 가장 긴 축제명, 기간은 최소 시작일 ~ 최대 종료일, 대표 포스터는 종료일이
 * 가장 늦은 공연의 포스터(동률이면 먼저 저장된 공연), 회차는 공연명에 가장 많이 나온 회차(동률이면 큰 값)다.
 * 대표 공연은 마지막까지 볼 수 있는 공연이라 이미 끝난 공연의 포스터가 카드에 남지 않는다.
 */
public record FestivalGroupSnapshot(
        String name,
        Integer roundNo,
        LocalDateTime startDate,
        LocalDateTime endDate,
        String posterUrl,
        Long representativePerformanceId,
        int performanceCount
) {

    public static FestivalGroupSnapshot of(List<FestivalPerformanceRow> rows) {
        FestivalPerformanceRow lastEnding = rows.stream()
                .min(Comparator.comparing(FestivalPerformanceRow::endOrStart, Comparator.reverseOrder())
                        .thenComparing(FestivalPerformanceRow::id))
                .orElseThrow();
        LocalDateTime startDate = rows.stream()
                .map(FestivalPerformanceRow::startDate)
                .min(Comparator.naturalOrder())
                .orElseThrow();

        List<FestivalName> names = rows.stream()
                .map(row -> FestivalName.from(row.title()).orElse(null))
                .filter(Objects::nonNull)
                .toList();
        String name = names.stream()
                .map(FestivalName::displayName)
                .max(Comparator.comparingInt(String::length).thenComparing(Comparator.naturalOrder()))
                .orElse(lastEnding.title());

        return new FestivalGroupSnapshot(name, mostCommonRound(names), startDate, lastEnding.endOrStart(),
                lastEnding.posterUrl(), lastEnding.id(), rows.size());
    }

    private static Integer mostCommonRound(List<FestivalName> names) {
        Map<Integer, Long> counts = names.stream()
                .map(FestivalName::roundNo)
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        return counts.entrySet().stream()
                .max(Map.Entry.<Integer, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .orElse(null);
    }
}

package com.yeogong.demo.performance.overseas.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 묶음 하나의 카드 값 — 묶음 재계산 배치가 회차들로 계산해 oversea_performance_group에 일괄 UPDATE한다.
 *
 * <p>대표 회차는 오늘 이후 가장 가까운 회차다(끝나지 않은 회차 중 시작일이 가장 이른 것, 없으면 가장 최근 회차).
 * ticketmasterId/url/판매 기간과 startDate는 대표 회차 값이고(대표 회차에 시작일이 없으면 묶음의 첫 회차 시작일),
 * endDate는 묶음 전체의 마지막 회차 날짜다. startDate를 대표 회차로 맞추는 이유는 목록의 정렬·기간 필터가 이 값을 쓰기
 * 때문이다 — 묶음 이전에 회차마다 카드였을 때처럼 "다음에 볼 수 있는 날짜"로 검색·정렬되고, 지난 회차 날짜에 머물지
 * 않는다. 수집 Job이 매일 전체 묶음을 다시 계산하므로 회차가 지나면 다음 날 대표 회차와 함께 넘어간다. 하루짜리 회차는 Ticketmaster가 종료일을 주지 않는 경우가 대부분이라 시작일을 그 회차의 마지막 날로 본다 — 그래서
 * 회차가 하나뿐이거나 모두 같은 날이면 endDate = startDate다(날짜 단위 컬럼이라 시각 정보는 없다).</p>
 */
public record OverseaGroupSnapshot(
        String ticketmasterId, String name, String genreId, String url, String imageUrl,
        String venueName, String city, CountryCode country, CountryTag countryTag,
        LocalDate startDate, LocalDate endDate,
        LocalDateTime salesStartDate, LocalDateTime salesEndDate,
        int eventCount) {

    /** 회차가 하나도 없으면 호출하지 않는다. */
    public static OverseaGroupSnapshot of(List<OverseaPerformance> events, LocalDate today) {
        OverseaPerformance rep = events.stream().min(representativeOrder(today)).orElseThrow();
        LocalDate first = events.stream().map(OverseaPerformance::getStartDate)
                .filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        LocalDate last = events.stream().map(OverseaGroupSnapshot::lastDayOf)
                .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);

        return new OverseaGroupSnapshot(
                rep.getTicketmasterId(), rep.getName(), rep.getGenreId(), rep.getUrl(), rep.getImageUrl(),
                rep.getVenueName(), rep.getCity(), rep.getCountry(), rep.getCountryTag(),
                rep.getStartDate() != null ? rep.getStartDate() : first,
                last,
                rep.getSalesStartDate(), rep.getSalesEndDate(),
                events.size());
    }

    // 끝나지 않은 회차 먼저(그 안에서는 시작일이 이른 순, 시작일 없으면 뒤) → 나머지는 시작일이 최근인 순 → id 큰 순.
    // 날짜가 둘 다 없는(일정 미정) 회차는 끝났는지 알 수 없어 "나머지"로 둔다.
    private static Comparator<OverseaPerformance> representativeOrder(LocalDate today) {
        return Comparator.comparing((OverseaPerformance e) -> !isUpcoming(e, today))
                .thenComparing(e -> isUpcoming(e, today) ? e.getStartDate() : null,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(OverseaPerformance::getStartDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(OverseaPerformance::getId, Comparator.nullsLast(Comparator.reverseOrder()));
    }

    private static boolean isUpcoming(OverseaPerformance e, LocalDate today) {
        LocalDate lastDay = lastDayOf(e);
        return lastDay != null && !lastDay.isBefore(today);
    }

    private static LocalDate lastDayOf(OverseaPerformance e) {
        return e.getEndDate() != null ? e.getEndDate() : e.getStartDate();
    }
}

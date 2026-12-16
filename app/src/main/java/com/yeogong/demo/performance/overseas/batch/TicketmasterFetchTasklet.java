package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.dto.TicketmasterEvent;
import com.yeogong.demo.performance.overseas.dto.TicketmasterEventsResponse;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Ticketmaster 이벤트 검색(/events.json)으로 해외 공연 회차를 모은다. 국가별·한 달 구간별로 나눠 호출하고, 한 구간에서는
 * 최대 {@link #MAX_RESULTS}건만 받는다 — API 자체 한도({@code size * page < 1000})보다 낮게 잡아 호출 수를 줄였다.
 * 정렬은 시작일 오름차순(date,asc)이라 한 구간이 상한을 넘으면 그 구간 앞쪽 날짜부터 채워진다.
 *
 * <p>한 구간 호출이 실패해도 나머지 구간은 계속 받고, 받은 만큼 저장한다. 호출마다 {@link TicketmasterApiRateLimiter}를
 * 거쳐 dev·prod가 같은 키를 써도 초당 호출 제한을 넘지 않게 한다. 호출 수는 주 국가 9곳 × 6개월 = 최소 54회, 구간마다
 * 최대 2쪽이라 최대 108회다.</p>
 */
@Slf4j
@RequiredArgsConstructor
public class TicketmasterFetchTasklet implements Tasklet {

    static final int SIZE = 50;
    // 국가·한 달 구간당 받는 최대 건수. 50건씩 0~1쪽(2번 호출)까지 받는다.
    static final int MAX_RESULTS = 100;
    private static final int ID_LOOKUP_CHUNK = 1000;
    private static final DateTimeFormatter ISO_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String apiKey;
    private final String startDateTime;
    private final String endDateTime;
    private final String segmentId;
    private final String genreId;
    private final List<CountryCode> countries;
    private final TicketmasterApiRateLimiter rateLimiter;
    private final OverseaPerformanceRepository repository;
    private final OverseaPerformanceJdbcRepository jdbcRepository;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        LocalDateTime start = LocalDateTime.parse(startDateTime, ISO_FMT);
        LocalDateTime end = LocalDateTime.parse(endDateTime, ISO_FMT);
        log.info("Ticketmaster fetch tasklet start - {} ~ {}, countries={}", startDateTime, endDateTime, countries);

        // 구간 경계에 걸친 이벤트가 두 번 올 수 있어 id로 중복을 걷어낸다.
        Map<String, TicketmasterEvent> events = new LinkedHashMap<>();
        for (CountryCode country : countries) {
            for (LocalDateTime from = start; from.isBefore(end); from = from.plusMonths(1)) {
                LocalDateTime to = from.plusMonths(1).isBefore(end) ? from.plusMonths(1) : end;
                for (int page = 0; page * SIZE < MAX_RESULTS; page++) {
                    rateLimiter.acquire();
                    TicketmasterEventsResponse response = fetch(country, from, to, page);
                    if (response == null) break;
                    response.getEvents().forEach(e -> events.putIfAbsent(e.getId(), e));
                    TicketmasterEventsResponse.PageInfo info = response.getPage();
                    if (info == null || page + 1 >= info.getTotalPages()) break;
                    if ((page + 1) * SIZE >= MAX_RESULTS) {
                        log.warn("Ticketmaster {} {}~{} 구간이 {}건이라 앞쪽 {}건만 받았다",
                                country, ISO_FMT.format(from), ISO_FMT.format(to), info.getTotalElements(), MAX_RESULTS);
                    }
                }
            }
        }
        log.info("Ticketmaster fetch: {} events received", events.size());
        if (events.isEmpty()) return RepeatStatus.FINISHED;

        save(new ArrayList<>(events.values()));
        return RepeatStatus.FINISHED;
    }

    private TicketmasterEventsResponse fetch(CountryCode country, LocalDateTime from, LocalDateTime to, int page) {
        String url = UriComponentsBuilder.fromUriString(baseUrl + "/events.json")
                .queryParam("apikey", apiKey)
                .queryParam("locale", "en-us")
                .queryParam("countryCode", country.name())
                .queryParam("startDateTime", ISO_FMT.format(from))
                .queryParam("endDateTime", ISO_FMT.format(to))
                .queryParam("segmentId", segmentId)
                .queryParam("genreId", genreId)
                .queryParam("sort", "date,asc")
                .queryParam("page", page)
                .queryParam("size", SIZE)
                .toUriString();
        try {
            String json = restTemplate.getForObject(url, String.class);
            return objectMapper.readValue(json, TicketmasterEventsResponse.class);
        } catch (Exception e) {
            log.error("Ticketmaster fetch API 호출 실패 - country={}, {}~{}, page={}: {}",
                    country, ISO_FMT.format(from), ISO_FMT.format(to), page, e.getMessage());
            return null;
        }
    }

    private void save(List<TicketmasterEvent> events) {
        List<String> ids = events.stream().map(TicketmasterEvent::getId).toList();
        // 국가×월 구간이 많아 IN 목록이 Postgres 바인드 파라미터 한도(32767)를 넘을 수 있어 나눠 조회한다.
        Set<String> existingIds = new HashSet<>();
        for (int i = 0; i < ids.size(); i += ID_LOOKUP_CHUNK) {
            repository.findAllByTicketmasterIdIn(ids.subList(i, Math.min(i + ID_LOOKUP_CHUNK, ids.size())))
                    .forEach(p -> existingIds.add(p.getTicketmasterId()));
        }

        Map<Boolean, List<TicketmasterEvent>> split = events.stream()
                .collect(Collectors.partitioningBy(e -> existingIds.contains(e.getId())));
        List<TicketmasterEvent> newEvents = split.get(false);
        List<TicketmasterEvent> existingEvents = split.get(true);

        if (!newEvents.isEmpty()) jdbcRepository.bulkInsert(newEvents);
        int regrouped = existingEvents.isEmpty() ? 0 : jdbcRepository.updateGrouping(existingEvents);
        log.info("Ticketmaster: {}건 신규 저장, 기존 {}건 중 {}건 묶음 기준·링크 갱신",
                newEvents.size(), existingEvents.size(), regrouped);
    }
}

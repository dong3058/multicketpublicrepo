package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.dto.TicketmasterEvent;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketmasterFetchTaskletTest {

    @Mock private RestTemplate restTemplate;
    @Mock private OverseaPerformanceRepository repository;
    @Mock private OverseaPerformanceJdbcRepository jdbcRepository;
    @Mock private TicketmasterApiRateLimiter rateLimiter;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<String> calledUrls = new ArrayList<>();

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<List<TicketmasterEvent>> eventsCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(List.class);
    }

    private TicketmasterFetchTasklet tasklet(String start, String end, List<CountryCode> countries) {
        return new TicketmasterFetchTasklet(restTemplate, objectMapper, "http://tm", "key", start, end,
                "seg", "genre", countries, rateLimiter, repository, jdbcRepository);
    }

    private static String event(String id, String attractionId, String venueId) {
        return """
                {"id":"%s","name":"Show %s","url":"https://tm/%s",
                 "_embedded":{"attractions":[{"id":"%s"}],"venues":[{"id":"%s"}]}}
                """.formatted(id, id, id, attractionId, venueId);
    }

    private static String page(int totalPages, int totalElements, String... events) {
        return """
                {"_embedded":{"events":[%s]},"page":{"size":50,"totalElements":%d,"totalPages":%d,"number":0}}
                """.formatted(String.join(",", events), totalElements, totalPages);
    }

    /** 요청 URL을 기록하고, 응답 결정 함수로 넘긴다. */
    private void respond(java.util.function.Function<Map<String, String>, String> responder) {
        when(restTemplate.getForObject(anyString(), eq(String.class))).thenAnswer(inv -> {
            String url = inv.getArgument(0);
            calledUrls.add(url);
            Map<String, String> params = UriComponentsBuilder.fromUriString(url).build().getQueryParams()
                    .toSingleValueMap();
            return responder.apply(params);
        });
    }

    @Test
    @DisplayName("국가별·한 달 구간별로 나눠 date,asc 정렬로 호출한다")
    void callsPerCountryAndMonth() throws Exception {
        respond(p -> page(1, 0));

        tasklet("2026-01-15T00:00:00Z", "2026-04-15T00:00:00Z", List.of(CountryCode.US, CountryCode.GB))
                .execute(null, null);

        List<Map<String, String>> params = calledUrls.stream()
                .map(u -> UriComponentsBuilder.fromUriString(u).build().getQueryParams().toSingleValueMap())
                .toList();
        assertThat(params).hasSize(6);
        verify(rateLimiter, times(6)).acquire();
        assertThat(params).allSatisfy(p -> {
            assertThat(p.get("sort")).isEqualTo("date,asc");
            assertThat(p.get("size")).isEqualTo("50");
        });
        assertThat(params.stream().map(p -> p.get("countryCode") + " " + p.get("startDateTime") + "~" + p.get("endDateTime")))
                .containsExactly(
                        "US 2026-01-15T00:00:00Z~2026-02-15T00:00:00Z",
                        "US 2026-02-15T00:00:00Z~2026-03-15T00:00:00Z",
                        "US 2026-03-15T00:00:00Z~2026-04-15T00:00:00Z",
                        "GB 2026-01-15T00:00:00Z~2026-02-15T00:00:00Z",
                        "GB 2026-02-15T00:00:00Z~2026-03-15T00:00:00Z",
                        "GB 2026-03-15T00:00:00Z~2026-04-15T00:00:00Z");
        verify(jdbcRepository, never()).bulkInsert(anyList());
    }

    @Test
    @DisplayName("다음 쪽이 있으면 이어 받되 구간당 100건(0~1쪽)에서 멈춘다")
    void pagesUntilDeepPagingLimit() throws Exception {
        respond(p -> page(36, 1800, event("E" + p.get("page"), "K", "V")));

        tasklet("2026-01-01T00:00:00Z", "2026-02-01T00:00:00Z", List.of(CountryCode.US)).execute(null, null);

        assertThat(calledUrls).hasSize(2);
        ArgumentCaptor<List<TicketmasterEvent>> inserted = eventsCaptor();
        verify(jdbcRepository).bulkInsert(inserted.capture());
        assertThat(inserted.getValue()).extracting(TicketmasterEvent::getId)
                .containsExactly("E0", "E1");
    }

    @Test
    @DisplayName("구간 경계로 중복된 이벤트는 한 번만 저장하고, 기존 회차는 묶음 기준만 갱신한다")
    void dedupesAndSplitsNewAndExisting() throws Exception {
        respond(p -> p.get("startDateTime").startsWith("2026-01")
                ? page(1, 2, event("OLD", "K1", "V1"), event("BOUNDARY", "K1", "V1"))
                : page(1, 2, event("BOUNDARY", "K1", "V1"), event("NEW", "K2", "V2")));
        OverseaPerformance existing = OverseaPerformance.builder().ticketmasterId("OLD").name("Show OLD").build();
        when(repository.findAllByTicketmasterIdIn(anyList())).thenReturn(List.of(existing));

        tasklet("2026-01-01T00:00:00Z", "2026-03-01T00:00:00Z", List.of(CountryCode.GB)).execute(null, null);

        ArgumentCaptor<List<TicketmasterEvent>> inserted = eventsCaptor();
        verify(jdbcRepository).bulkInsert(inserted.capture());
        assertThat(inserted.getValue()).extracting(TicketmasterEvent::getId).containsExactly("BOUNDARY", "NEW");
        assertThat(inserted.getValue()).extracting(TicketmasterEvent::getGroupKey)
                .containsExactly("A:K1|V:V1", "A:K2|V:V2");

        ArgumentCaptor<List<TicketmasterEvent>> updated = eventsCaptor();
        verify(jdbcRepository).updateGrouping(updated.capture());
        assertThat(updated.getValue()).extracting(TicketmasterEvent::getId).containsExactly("OLD");
    }

    @Test
    @DisplayName("한 구간 호출이 실패해도 나머지 구간에서 받은 이벤트는 저장한다")
    void failedCall_doesNotStopOthers() throws Exception {
        when(restTemplate.getForObject(anyString(), eq(String.class))).thenAnswer(inv -> {
            String url = inv.getArgument(0);
            if (url.contains("countryCode=US")) throw new ResourceAccessException("timeout");
            return page(1, 1, event("GB1", "K", "V"));
        });

        tasklet("2026-01-01T00:00:00Z", "2026-02-01T00:00:00Z", List.of(CountryCode.US, CountryCode.GB))
                .execute(null, null);

        ArgumentCaptor<List<TicketmasterEvent>> inserted = eventsCaptor();
        verify(jdbcRepository).bulkInsert(inserted.capture());
        assertThat(inserted.getValue().stream().map(TicketmasterEvent::getId).collect(Collectors.toList()))
                .containsExactly("GB1");
    }
}

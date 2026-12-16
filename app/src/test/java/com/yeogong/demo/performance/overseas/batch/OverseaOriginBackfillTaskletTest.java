package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OverseaOriginBackfillTaskletTest {

    private static final String DETAIL_JSON = """
            {"sales":{"public":{"endDateTime":"2026-11-10T10:00:00Z"}},
             "dates":{"start":{"localDate":"2026-11-10","dateTime":"2026-11-10T10:00:00Z"},
             "timezone":"Europe/London","spanMultipleDays":false}}
            """;

    @Mock private RestTemplate restTemplate;
    @Mock private OverseaPerformanceRepository repository;

    private OverseaOriginBackfillTasklet tasklet;

    @BeforeEach
    void setUp() {
        tasklet = new OverseaOriginBackfillTasklet(restTemplate, new ObjectMapper(), "https://tm.test", "key", repository, 0L);
    }

    private OverseaPerformance performance(long id, String ticketmasterId) {
        OverseaPerformance performance = OverseaPerformance.builder().ticketmasterId(ticketmasterId).build();
        ReflectionTestUtils.setField(performance, "id", id);
        return performance;
    }

    private void stubTargets(long lastId, OverseaPerformance... targets) {
        when(repository.findOriginBackfillTargets(eq(lastId), any())).thenReturn(List.of(targets));
    }

    @Test
    @DisplayName("대상이 없으면 API를 호출하지 않고 끝난다")
    void noTargets_finishes() throws Exception {
        stubTargets(0L);

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.FINISHED);

        verify(restTemplate, never()).getForObject(anyString(), any());
    }

    @Test
    @DisplayName("메타데이터를 채우고 dateTime이 있는 날짜는 바꾸지 않으며, 다음 페이지는 마지막 id 뒤부터 읽는다")
    void success_fillsOriginOnly() throws Exception {
        OverseaPerformance performance = performance(7L, "TM-7");
        LocalDate kstStart = LocalDate.of(2026, 1, 1);
        LocalDateTime kstSalesEnd = LocalDateTime.of(2026, 1, 1, 12, 0);
        performance.updateDetail(null, null, null, null, null, null, null, null,
                kstStart, null, null, kstSalesEnd, null);
        stubTargets(0L, performance);
        when(restTemplate.getForObject(contains("/events/TM-7"), eq(String.class))).thenReturn(DETAIL_JSON);

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.CONTINUABLE);

        assertThat(performance.getOriginTimezone()).isEqualTo("Europe/London");
        assertThat(performance.getSpanMultipleDays()).isFalse();
        assertThat(performance.getOriginSyncedAt()).isNotNull();
        assertThat(performance.getStartDate()).isEqualTo(kstStart);
        assertThat(performance.getEndDate()).isNull();
        assertThat(performance.getSalesEndDate()).isEqualTo(kstSalesEnd);
        verify(repository).saveAll(List.of(performance));

        stubTargets(7L);
        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.FINISHED);
    }

    @Test
    @DisplayName("응답에 dateTime이 없으면 이전 규칙으로 저장된 현지 날짜를 비운다")
    void dateTimeMissing_clearsLegacyLocalDate() throws Exception {
        OverseaPerformance performance = performance(8L, "TM-8");
        performance.updateDetail(null, null, null, null, null, null, null, null,
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 2), null, null, null);
        stubTargets(0L, performance);
        when(restTemplate.getForObject(contains("/events/TM-8"), eq(String.class))).thenReturn("""
                {"dates":{"start":{"localDate":"2026-11-01","noSpecificTime":true},"end":{"localDate":"2026-11-02"}}}
                """);

        tasklet.execute(null, null);

        assertThat(performance.getStartDate()).isNull();
        assertThat(performance.getEndDate()).isNull();
        assertThat(performance.getOriginSyncedAt()).isNotNull();
    }

    @Test
    @DisplayName("404면 표시만 남기고 다음 공연을 처리한다")
    void notFound_skips() throws Exception {
        OverseaPerformance gone = performance(1L, "GONE");
        OverseaPerformance next = performance(2L, "NEXT");
        stubTargets(0L, gone, next);
        when(restTemplate.getForObject(contains("/events/GONE"), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));
        when(restTemplate.getForObject(contains("/events/NEXT"), eq(String.class))).thenReturn(DETAIL_JSON);

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.CONTINUABLE);

        assertThat(gone.getOriginSyncedAt()).isNotNull();
        assertThat(gone.getOriginTimezone()).isNull();
        assertThat(next.getOriginSyncedAt()).isNotNull();
    }

    @Test
    @DisplayName("429면 표시를 남기지 않고 이번 실행을 끝내되 앞서 처리한 공연은 저장한다")
    void tooManyRequests_stops() throws Exception {
        OverseaPerformance done = performance(1L, "DONE");
        OverseaPerformance limited = performance(2L, "LIMITED");
        OverseaPerformance untouched = performance(3L, "UNTOUCHED");
        stubTargets(0L, done, limited, untouched);
        when(restTemplate.getForObject(contains("/events/DONE"), eq(String.class))).thenReturn(DETAIL_JSON);
        when(restTemplate.getForObject(contains("/events/LIMITED"), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "Too Many", null, null, null));

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.FINISHED);

        assertThat(done.getOriginSyncedAt()).isNotNull();
        assertThat(limited.getOriginSyncedAt()).isNull();
        assertThat(untouched.getOriginSyncedAt()).isNull();
        verify(restTemplate, never()).getForObject(contains("/events/UNTOUCHED"), eq(String.class));
        verify(repository).saveAll(any());
    }

    @Test
    @DisplayName("일시적 실패는 표시를 남기지 않고 다음 공연으로 넘어간다")
    void transientFailure_continues() throws Exception {
        OverseaPerformance broken = performance(1L, "BROKEN");
        OverseaPerformance next = performance(2L, "NEXT");
        stubTargets(0L, broken, next);
        when(restTemplate.getForObject(contains("/events/BROKEN"), eq(String.class)))
                .thenThrow(new ResourceAccessException("timeout"));
        when(restTemplate.getForObject(contains("/events/NEXT"), eq(String.class))).thenReturn(DETAIL_JSON);

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.CONTINUABLE);

        assertThat(broken.getOriginSyncedAt()).isNull();
        assertThat(next.getOriginSyncedAt()).isNotNull();
    }
}

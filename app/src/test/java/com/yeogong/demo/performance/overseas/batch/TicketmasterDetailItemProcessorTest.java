package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketmasterDetailItemProcessorTest {

    @Mock private RestTemplate restTemplate;
    @Mock private OverseaPerformanceRepository repository;
    @Mock private TicketmasterApiRateLimiter rateLimiter;

    private OverseaPerformance process(String json) throws Exception {
        when(repository.findById(1L)).thenReturn(Optional.of(
                OverseaPerformance.builder().ticketmasterId("TM-1").build()));
        when(restTemplate.getForObject(anyString(), eq(String.class))).thenReturn(json);
        return new TicketmasterDetailItemProcessor(restTemplate, new ObjectMapper(), "https://tm.test", "key", repository,
                rateLimiter).process(1L);
    }

    @Test
    @DisplayName("dateTime이 있으면 KST 날짜로 저장하고 메타데이터를 남긴다")
    void dateTime_savedAsKstDate() throws Exception {
        OverseaPerformance performance = process("""
                {"dates":{"start":{"localDate":"2026-10-31","dateTime":"2026-10-31T19:30:00Z"},
                 "timezone":"Europe/London","spanMultipleDays":false}}
                """);

        assertThat(performance.getStartDate()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(performance.getEndDate()).isNull();
        assertThat(performance.getOriginTimezone()).isEqualTo("Europe/London");
        assertThat(performance.getSpanMultipleDays()).isFalse();
        assertThat(performance.getOriginSyncedAt()).isNotNull();
    }

    @Test
    @DisplayName("dateTime이 없으면 localDate가 있어도 날짜를 null로 저장한다")
    void noDateTime_savedAsNull() throws Exception {
        OverseaPerformance performance = process("""
                {"dates":{"start":{"localDate":"2026-11-01","noSpecificTime":true},"end":{"localDate":"2026-11-02"}}}
                """);

        assertThat(performance.getStartDate()).isNull();
        assertThat(performance.getEndDate()).isNull();
        assertThat(performance.getDetailSyncedAt()).isNotNull();
    }
}

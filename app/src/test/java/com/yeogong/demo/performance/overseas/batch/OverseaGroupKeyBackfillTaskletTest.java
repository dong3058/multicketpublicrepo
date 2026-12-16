package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.EventRef;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.ResolvedKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OverseaGroupKeyBackfillTaskletTest {

    private static final String DETAIL_JSON = """
            {"_embedded":{"venues":[{"id":"V1","name":"Victoria Palace"}],"attractions":[{"id":"K1"}]}}
            """;
    private static final String NO_VENUE_JSON = """
            {"_embedded":{"attractions":[{"id":"K1"}]}}
            """;

    @Mock private RestTemplate restTemplate;
    @Mock private OverseaGroupBackfillJdbcRepository repository;
    @Mock private TicketmasterApiRateLimiter rateLimiter;

    private OverseaGroupKeyBackfillTasklet tasklet;

    @BeforeEach
    void setUp() {
        tasklet = tasklet(100);
    }

    private OverseaGroupKeyBackfillTasklet tasklet(int maxCalls) {
        return new OverseaGroupKeyBackfillTasklet(restTemplate, new ObjectMapper(), "https://tm.test", "key", repository,
                rateLimiter, maxCalls);
    }

    private static EventRef target(long id, String ticketmasterId) {
        return new EventRef(id, "Hamilton", ticketmasterId);
    }

    private void stubTargets(long lastId, EventRef... targets) {
        when(repository.findEventKeyTargets(eq(lastId), anyInt())).thenReturn(List.of(targets));
    }

    @Test
    @DisplayName("대상이 없으면 API를 호출하지 않고 끝난다")
    void noTargets_finishes() throws Exception {
        stubTargets(0L);

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.FINISHED);

        verify(restTemplate, never()).getForObject(anyString(), any());
    }

    @Test
    @DisplayName("상세의 attraction·venue로 묶음 키를 다시 정해 저장하고, 다음 페이지는 마지막 id 뒤부터 읽는다")
    void success_resolvesKey() throws Exception {
        stubTargets(0L, target(7L, "TM-7"));
        when(restTemplate.getForObject(contains("/events/TM-7"), eq(String.class))).thenReturn(DETAIL_JSON);

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.CONTINUABLE);

        verify(repository).updateResolvedKeys(eq(List.of(new ResolvedKey(7L, "K1", "V1", "A:K1|V:V1"))), any());
        verify(repository).markKeyChecked(eq(List.of()), any());

        stubTargets(7L);
        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.FINISHED);
    }

    @Test
    @DisplayName("상세에도 venue가 없으면 키는 EVENT 그대로 저장해 확인 표시를 남긴다")
    void noVenue_keepsEventKey() throws Exception {
        stubTargets(0L, target(1L, "TM-1"));
        when(restTemplate.getForObject(anyString(), eq(String.class))).thenReturn(NO_VENUE_JSON);

        tasklet.execute(null, null);

        verify(repository).updateResolvedKeys(eq(List.of(new ResolvedKey(1L, "K1", null, "E:TM-1"))), any());
    }

    @Test
    @DisplayName("404면 확인 표시만 남기고, 일시적 실패는 표시 없이 다음 공연으로 넘어간다")
    void notFoundAndTransientFailure() throws Exception {
        stubTargets(0L, target(1L, "TM-GONE"), target(2L, "TM-FLAKY"));
        when(restTemplate.getForObject(contains("TM-GONE"), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "nf", null, null, null));
        when(restTemplate.getForObject(contains("TM-FLAKY"), eq(String.class)))
                .thenThrow(new ResourceAccessException("timeout"));

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.CONTINUABLE);

        verify(repository).markKeyChecked(eq(List.of(1L)), any());
        verify(repository).updateResolvedKeys(eq(List.of()), any());
    }

    @Test
    @DisplayName("한 번 실행의 호출 상한에 닿으면 남은 회차는 다음 실행으로 넘긴다")
    void stopsAtMaxCalls() throws Exception {
        OverseaGroupKeyBackfillTasklet capped = tasklet(2);
        when(repository.findEventKeyTargets(0L, 2)).thenReturn(List.of(target(1L, "TM-1"), target(2L, "TM-2")));
        when(restTemplate.getForObject(anyString(), eq(String.class))).thenReturn(DETAIL_JSON);

        assertThat(capped.execute(null, null)).isEqualTo(RepeatStatus.CONTINUABLE);
        assertThat(capped.execute(null, null)).isEqualTo(RepeatStatus.FINISHED);

        verify(rateLimiter, times(2)).acquire();
        verify(repository, never()).findEventKeyTargets(eq(2L), anyInt());
    }

    @Test
    @DisplayName("429면 남은 공연을 건너뛰고 이번 실행을 끝낸다")
    void tooManyRequests_stops() throws Exception {
        stubTargets(0L, target(1L, "TM-1"), target(2L, "TM-2"));
        when(restTemplate.getForObject(contains("TM-1"), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "limit", null, null, null));

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.FINISHED);

        verify(restTemplate, never()).getForObject(contains("TM-2"), eq(String.class));
        verify(repository).updateResolvedKeys(eq(List.of()), any());
        verify(repository).markKeyChecked(eq(List.of()), any());
    }
}

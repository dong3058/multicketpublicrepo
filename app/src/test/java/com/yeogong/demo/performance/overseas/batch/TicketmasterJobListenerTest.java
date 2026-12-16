package com.yeogong.demo.performance.overseas.batch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;
import org.springframework.batch.item.ExecutionContext;

import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class TicketmasterJobListenerTest {

    private final JobExecutionListener listener =
            new TicketmasterBatchConfig(null, null, null, null, null, null, null, null, null, null, null, null, null).ticketmasterJobListener();

    @Test
    @DisplayName("최초 실행은 현재 시각부터 6개월 뒤까지를 수집 구간으로 잡는다")
    void beforeJob_setsWindowFromNowToSixMonthsLater() {
        Instant before = Instant.now().minusSeconds(1);
        JobExecution execution = new JobExecution(1L);

        listener.beforeJob(execution);

        ExecutionContext context = execution.getExecutionContext();
        Instant start = Instant.parse(context.getString("startDateTime"));
        Instant end = Instant.parse(context.getString("endDateTime"));
        assertThat(start).isBetween(before, Instant.now());
        assertThat(end.atOffset(ZoneOffset.UTC)).isEqualTo(start.atOffset(ZoneOffset.UTC).plusMonths(6));
    }

    @Test
    @DisplayName("재시작은 최초 실행의 수집 구간을 그대로 유지한다")
    void beforeJob_keepsWindowOnRestart() {
        JobExecution execution = new JobExecution(1L);
        ExecutionContext context = execution.getExecutionContext();
        context.put("schedulerRunAt", "2026-10-01T00:00:00");
        context.put("startDateTime", "2026-10-01T00:00:00Z");
        context.put("endDateTime", "2026-10-31T00:00:00Z");

        listener.beforeJob(execution);

        assertThat(context.getString("startDateTime")).isEqualTo("2026-10-01T00:00:00Z");
        assertThat(context.getString("endDateTime")).isEqualTo("2026-10-31T00:00:00Z");
    }
}

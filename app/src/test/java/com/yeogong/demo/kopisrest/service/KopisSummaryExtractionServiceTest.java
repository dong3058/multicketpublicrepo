package com.yeogong.demo.kopisrest.service;

import com.yeogong.demo.kopisrest.port.KopisPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.kopisrest.dto.OrderAggregateRow;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.kopisrest.mapper.KopisSummaryItemMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("KopisSummaryExtractionService — 집계 스테이징과 재실행 시 건너뛰기")
class KopisSummaryExtractionServiceTest {

    private static final LocalDate TARGET = LocalDate.of(2026, 10, 1);
    private static final LocalDateTime FROM = TARGET.atStartOfDay();
    private static final LocalDateTime TO = TARGET.plusDays(1).atStartOfDay();

    @Mock private KopisPort kopisPort;

    private KopisSummaryExtractionService service;

    @BeforeEach
    void setUp() {
        service = new KopisSummaryExtractionService(kopisPort, new KopisSummaryItemMapper(),
                new ObjectMapper());
    }

    @Test
    @DisplayName("파티션 범위에 이미 스테이징된 집계가 있으면 집계 쿼리도 저장도 하지 않는다")
    void stageAggregates_alreadyStaged_skips() {
        when(kopisPort.existsStagedSummary(KopisOutboundGubun.DAILY_SUM, TARGET, 1L, 50L))
                .thenReturn(true);

        service.stageAggregates(KopisOutboundGubun.DAILY_SUM, TARGET, FROM, TO, 1L, 50L);

        verify(kopisPort, never()).getAggregates(any(), any(), any(), any());
        verify(kopisPort, never()).save(any());
    }

    @Test
    @DisplayName("스테이징된 집계가 없으면 공연·회차별 집계를 회차 id 순서 키로 저장한다")
    void stageAggregates_notStaged_savesRows() {
        when(kopisPort.existsStagedSummary(KopisOutboundGubun.DAILY_SUM, TARGET, 1L, 50L))
                .thenReturn(false);
        when(kopisPort.getAggregates(1L, 50L, FROM, TO)).thenReturn(List.of(
                new OrderAggregateRow(3L, "공연", "극장", 31L, LocalDateTime.of(2026, 10, 8, 19, 0), 8L, 0L, 240_000L, 0L)));

        service.stageAggregates(KopisOutboundGubun.DAILY_SUM, TARGET, FROM, TO, 1L, 50L);

        ArgumentCaptor<KopisOutboundItem> saved = ArgumentCaptor.forClass(KopisOutboundItem.class);
        verify(kopisPort).save(saved.capture());
        assertThat(saved.getValue().getGubun()).isEqualTo(KopisOutboundGubun.DAILY_SUM);
        assertThat(saved.getValue().getTargetDate()).isEqualTo(TARGET);
        assertThat(saved.getValue().getSortKey()).isEqualTo(31L);
    }
}

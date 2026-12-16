package com.yeogong.demo.kopisrest.service;

import com.yeogong.demo.kopisrest.port.KopisPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.kopisrest.dto.OrderAggregateRow;
import com.yeogong.demo.kopisrest.dto.SummaryItem;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.kopisrest.mapper.KopisSummaryItemMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * dailysumList/monthlysumList 추출 파티션 Worker 전용 — [minPerformanceId, maxPerformanceId] 범위의
 * 공연·회차 집계를 {@code KopisOutboundItem}으로 스테이징한다.
 *
 * <p>{@code sortKey}는 {@code TicketDate.id}(전역 유일 auto-increment)를 그대로 쓴다 — 각 파티션이
 * 서로 겹치지 않는 performance_id 구간만 담당하므로 별도 조율 없이도 전송 순서가 전역적으로
 * 일관된다.</p>
 *
 * <p>같은 날짜(월별은 같은 달)를 새 실행으로 다시 돌려도 집계가 두 번 쌓이지 않도록, 파티션 범위에 이미 스테이징된
 * 집계 행이 있으면 추출을 건너뛴다. 이 판정은 파티션 단위여야 한다 — 날짜 전체로 판정하면 먼저 끝난 파티션이 넣은
 * 행 때문에 다른 파티션이 자기 범위를 건너뛴다. 파티션 하나의 추출은 이 메서드의 트랜잭션 하나라 그 범위는 전부
 * 있거나 전부 없다(중간까지만 남는 일이 없다). 건너뛴 범위의 PENDING 행은 전송 Step이 그대로 이어서 보내고,
 * 이미 SENT인 행은 다시 보내지 않는다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KopisSummaryExtractionService {

    private final KopisPort kopisPort;
    private final KopisSummaryItemMapper kopisSummaryItemMapper;
    private final ObjectMapper objectMapper;

    @Transactional
    public void stageAggregates(KopisOutboundGubun gubun, LocalDate targetDate,
                                 LocalDateTime from, LocalDateTime to,
                                 Long minPerformanceId, Long maxPerformanceId) {
        if (kopisPort.existsStagedSummary(gubun, targetDate, minPerformanceId, maxPerformanceId)) {
            log.info("[KopisOutbound] {} {} 공연 id [{}, {}] 집계는 이미 스테이징돼 추출을 건너뜁니다.",
                    gubun, targetDate, minPerformanceId, maxPerformanceId);
            return;
        }

        List<OrderAggregateRow> rows =
                kopisPort.getAggregates(minPerformanceId, maxPerformanceId, from, to);

        for (OrderAggregateRow row : rows) {
            SummaryItem item = kopisSummaryItemMapper.toSummaryItem(row, targetDate);
            kopisPort.save(
                    KopisOutboundItem.builder()
                            .gubun(gubun)
                            .targetDate(targetDate)
                            .sortKey(row.ticketDateId())
                            .payload(serialize(item))
                            .build());
        }
    }

    private String serialize(SummaryItem item) {
        try {
            return objectMapper.writeValueAsString(item);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("[KopisOutbound] 집계 항목 직렬화 실패", e);
        }
    }
}

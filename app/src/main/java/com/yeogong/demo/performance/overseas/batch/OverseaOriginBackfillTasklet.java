package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.domain.OverseaOriginDates;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.dto.TicketmasterEventDetail;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 원본 메타데이터가 비어 있는 해외 공연을 한 건씩 상세 API로 다시 조회해 채운다. 응답에 dateTime이 없는 날짜는
 * 비우고, 그 밖의 start_date, end_date, sales_* 값은 바꾸지 않는다.
 * execute 한 번이 페이지 하나이자 트랜잭션 하나라, 중간에 멈춰도 앞서 처리한 페이지는 남고 다음 실행이
 * origin_synced_at이 NULL인 행부터 이어서 처리한다.
 *
 * <ul>
 *   <li>404: 더 이상 없는 공연이라 표시만 남겨 다시 조회하지 않는다.</li>
 *   <li>401·403·429: 남은 공연도 똑같이 실패하므로 이번 실행을 끝내고 다음 실행에 맡긴다.</li>
 *   <li>그 밖의 실패: 일시적일 수 있어 표시를 남기지 않고 다음 공연으로 넘어간다.</li>
 * </ul>
 */
@Slf4j
@RequiredArgsConstructor
public class OverseaOriginBackfillTasklet implements Tasklet {

    private static final int PAGE_SIZE = 20;

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String apiKey;
    private final OverseaPerformanceRepository repository;
    private final long requestIntervalMillis;

    private long lastId = 0L;
    private int updated = 0;
    private int skipped = 0;
    private int failed = 0;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws Exception {
        List<OverseaPerformance> targets = repository.findOriginBackfillTargets(lastId, PageRequest.of(0, PAGE_SIZE));
        if (targets.isEmpty()) {
            logSummary("완료");
            return RepeatStatus.FINISHED;
        }

        boolean stop = false;
        for (OverseaPerformance performance : targets) {
            lastId = performance.getId();
            try {
                backfill(performance);
                updated++;
            } catch (HttpClientErrorException.NotFound e) {
                performance.markOriginSkipped(LocalDateTime.now());
                skipped++;
                log.info("[OverseaOriginBackfill] 상세 API에 없는 공연이라 건너뜀 — id={}, ticketmasterId={}",
                        performance.getId(), performance.getTicketmasterId());
            } catch (HttpClientErrorException.TooManyRequests | HttpClientErrorException.Unauthorized
                     | HttpClientErrorException.Forbidden e) {
                log.error("[OverseaOriginBackfill] 호출이 거부돼 이번 실행을 중단함 — status={}", e.getStatusCode());
                stop = true;
                break;
            } catch (Exception e) {
                failed++;
                log.warn("[OverseaOriginBackfill] 처리 실패, 다음 실행에서 재시도 — id={}, ticketmasterId={}, error={}",
                        performance.getId(), performance.getTicketmasterId(), e.getMessage());
            }
            pause();
        }
        repository.saveAll(targets);

        if (stop) {
            logSummary("중단");
            return RepeatStatus.FINISHED;
        }
        return RepeatStatus.CONTINUABLE;
    }

    private void backfill(OverseaPerformance performance) throws Exception {
        String url = UriComponentsBuilder.fromUriString(baseUrl + "/events/" + performance.getTicketmasterId())
                .queryParam("apikey", apiKey)
                .queryParam("locale", "en-us")
                .toUriString();
        String json = restTemplate.getForObject(url, String.class);
        TicketmasterEventDetail detail = objectMapper.readValue(json, TicketmasterEventDetail.class);
        performance.applyOrigin(OverseaOriginDates.from(detail), LocalDateTime.now());
    }

    // 일일 호출 한도를 함께 쓰는 수집 배치에 영향을 덜 주도록 호출 간격을 둔다.
    private void pause() throws InterruptedException {
        if (requestIntervalMillis > 0) Thread.sleep(requestIntervalMillis);
    }

    private void logSummary(String result) {
        log.info("[OverseaOriginBackfill] {} — 갱신 {}건, 404 건너뜀 {}건, 실패 {}건", result, updated, skipped, failed);
    }
}

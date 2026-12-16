package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.domain.OverseaGroupKey;
import com.yeogong.demo.performance.overseas.dto.TicketmasterEventDetail;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.EventRef;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.ResolvedKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * EVENT 묶음(회차 단독 카드)에 속한 회차를 한 건씩 상세 API로 다시 조회해 attraction/venue id와 묶음 키를 채운다. 수집 범위
 * (6개월·수집 국가) 밖의 기존 회차는 목록 호출에 다시 나오지 않아, 이 백필이 아니면 계속 1회차 묶음으로 남는다.
 * 키만 고치고 실제 묶음 이동·즐겨찾기 이동은 다음 Ticketmaster 수집 Job의 묶음 재계산 단계가 한다.
 *
 * <p>execute 한 번이 페이지 하나이자 트랜잭션 하나라, 중간에 멈춰도 앞서 처리한 페이지는 남고 다음 실행이
 * group_key_synced_at이 NULL인 행부터 이어서 처리한다. dev·prod가 같은 키의 하루 호출 한도를 나눠 쓰므로 한 번 실행에
 * {@code maxCalls}건까지만 부르고, 남은 회차는 다음 실행(다음 기동)에서 이어간다. 저장은 바꾸는 컬럼만 JDBC로 UPDATE한다 — 수집 Job이 같은 회차의
 * group_id·url을 동시에 고쳐도 덮지 않는다.</p>
 *
 * <ul>
 *   <li>404: 더 이상 없는 공연이라 표시만 남겨 다시 조회하지 않는다.</li>
 *   <li>401·403·429: 남은 공연도 똑같이 실패하므로 이번 실행을 끝내고 다음 실행에 맡긴다.</li>
 *   <li>그 밖의 실패: 일시적일 수 있어 표시를 남기지 않고 다음 공연으로 넘어간다.</li>
 * </ul>
 */
@Slf4j
@RequiredArgsConstructor
public class OverseaGroupKeyBackfillTasklet implements Tasklet {

    private static final int PAGE_SIZE = 20;

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String apiKey;
    private final OverseaGroupBackfillJdbcRepository backfillRepository;
    private final TicketmasterApiRateLimiter rateLimiter;
    private final int maxCalls;

    private long lastId = 0L;
    private int calls = 0;
    private int updated = 0;
    private int skipped = 0;
    private int failed = 0;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) throws Exception {
        if (calls >= maxCalls) {
            logSummary("이번 실행 상한(" + maxCalls + "건) 도달, 다음 실행에서 이어감");
            return RepeatStatus.FINISHED;
        }
        List<EventRef> targets = backfillRepository.findEventKeyTargets(lastId,
                Math.min(PAGE_SIZE, maxCalls - calls));
        if (targets.isEmpty()) {
            logSummary("완료");
            return RepeatStatus.FINISHED;
        }

        List<ResolvedKey> resolved = new ArrayList<>();
        List<Long> checked = new ArrayList<>();
        boolean stop = false;
        for (EventRef target : targets) {
            lastId = target.id();
            calls++;
            try {
                TicketmasterEventDetail detail = fetch(target.ticketmasterId());
                String attractionId = detail.getFirstAttractionId();
                String venueId = detail.getFirstVenueId();
                resolved.add(new ResolvedKey(target.id(), attractionId, venueId,
                        OverseaGroupKey.of(attractionId, venueId, target.name(), target.ticketmasterId())));
                updated++;
            } catch (HttpClientErrorException.NotFound e) {
                checked.add(target.id());
                skipped++;
                log.info("[OverseaGroupBackfill] 상세 API에 없는 공연이라 건너뜀 — id={}, ticketmasterId={}",
                        target.id(), target.ticketmasterId());
            } catch (HttpClientErrorException.TooManyRequests | HttpClientErrorException.Unauthorized
                     | HttpClientErrorException.Forbidden e) {
                log.error("[OverseaGroupBackfill] 호출이 거부돼 이번 실행을 중단함 — status={}", e.getStatusCode());
                stop = true;
                break;
            } catch (Exception e) {
                failed++;
                log.warn("[OverseaGroupBackfill] 처리 실패, 다음 실행에서 재시도 — id={}, ticketmasterId={}, error={}",
                        target.id(), target.ticketmasterId(), e.getMessage());
            }
        }
        LocalDateTime now = LocalDateTime.now();
        backfillRepository.updateResolvedKeys(resolved, now);
        backfillRepository.markKeyChecked(checked, now);

        if (stop) {
            logSummary("중단");
            return RepeatStatus.FINISHED;
        }
        return RepeatStatus.CONTINUABLE;
    }

    private TicketmasterEventDetail fetch(String ticketmasterId) throws Exception {
        rateLimiter.acquire();
        String url = UriComponentsBuilder.fromUriString(baseUrl + "/events/" + ticketmasterId)
                .queryParam("apikey", apiKey)
                .queryParam("locale", "en-us")
                .toUriString();
        return objectMapper.readValue(restTemplate.getForObject(url, String.class), TicketmasterEventDetail.class);
    }

    private void logSummary(String result) {
        log.info("[OverseaGroupBackfill] EVENT 묶음 키 {} — 갱신 {}건, 404 건너뜀 {}건, 실패 {}건", result, updated, skipped, failed);
    }
}

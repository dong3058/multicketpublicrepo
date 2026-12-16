package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.domain.OverseaGroupKey;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.EventKey;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.KeySource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;

import java.util.List;

/**
 * 묶음 키가 없는 회차(묶음 도입 전에 저장된 회차)를 id 순으로 읽어 {@link OverseaGroupKey}로 키를 채운다. API는 부르지
 * 않는다 — attraction/venue id가 없는 기존 회차는 E: 키(회차 단독)가 되고, 실제 묶음 키는 이 Job의 마지막 단계
 * (OverseaGroupKeyBackfillTasklet)가 상세 API로 채운다. execute 한 번이 페이지 하나이자 트랜잭션 하나다.
 */
@Slf4j
@RequiredArgsConstructor
public class OverseaGroupKeyFillTasklet implements Tasklet {

    static final int PAGE_SIZE = 500;

    private final OverseaGroupBackfillJdbcRepository backfillRepository;

    private long lastId = 0L;
    private int filled = 0;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        List<KeySource> sources = backfillRepository.findEventsWithoutKey(lastId, PAGE_SIZE);
        if (sources.isEmpty()) {
            log.info("[OverseaGroupBackfill] 회차 묶음 키 채움 {}건", filled);
            return RepeatStatus.FINISHED;
        }
        backfillRepository.updateGroupKeys(sources.stream()
                .map(s -> new EventKey(s.id(), OverseaGroupKey.of(s.attractionId(), s.venueId(), s.name(), s.ticketmasterId())))
                .toList());
        lastId = sources.get(sources.size() - 1).id();
        filled += sources.size();
        return RepeatStatus.CONTINUABLE;
    }
}

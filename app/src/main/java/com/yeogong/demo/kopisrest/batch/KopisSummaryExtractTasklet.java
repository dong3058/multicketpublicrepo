package com.yeogong.demo.kopisrest.batch;

import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.service.KopisSummaryExtractionService;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** performance_id 파티션 구간 하나를 집계해 {@code KopisOutboundItem}으로 스테이징하는 Worker Tasklet. */
@RequiredArgsConstructor
public class KopisSummaryExtractTasklet implements Tasklet {

    private final KopisSummaryExtractionService kopisSummaryExtractionService;
    private final KopisOutboundGubun gubun;
    private final LocalDate targetDate;
    private final LocalDateTime from;
    private final LocalDateTime to;
    private final Long partitionMinId;
    private final Long partitionMaxId;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        if (partitionMinId <= partitionMaxId) {
            kopisSummaryExtractionService.stageAggregates(gubun, targetDate, from, to, partitionMinId, partitionMaxId);
        }
        return RepeatStatus.FINISHED;
    }
}

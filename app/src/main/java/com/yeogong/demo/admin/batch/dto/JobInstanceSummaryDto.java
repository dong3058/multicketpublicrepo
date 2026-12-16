package com.yeogong.demo.admin.batch.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Schema(description = "배치 JobInstance 요약 — 가장 최근 JobExecution 기준 상태")
public class JobInstanceSummaryDto {

    @Schema(description = "JobInstance ID — 재실행 API 호출 시 사용", example = "12")
    private final Long jobInstanceId;

    @Schema(description = "Job 이름", example = "settlementGenerationJob")
    private final String jobName;

    @Schema(description = "가장 최근 JobExecution의 상태(BatchStatus)", example = "FAILED")
    private final String status;

    @Schema(description = "가장 최근 JobExecution ID", example = "45")
    private final Long jobExecutionId;

    @Schema(description = "가장 최근 JobExecution 시작 시각")
    private final LocalDateTime startTime;

    @Schema(description = "가장 최근 JobExecution 종료 시각 — 아직 끝나지 않았으면 null")
    private final LocalDateTime endTime;

    public JobInstanceSummaryDto(Long jobInstanceId, String jobName, String status,
                                  Long jobExecutionId, LocalDateTime startTime, LocalDateTime endTime) {
        this.jobInstanceId = jobInstanceId;
        this.jobName = jobName;
        this.status = status;
        this.jobExecutionId = jobExecutionId;
        this.startTime = startTime;
        this.endTime = endTime;
    }
}

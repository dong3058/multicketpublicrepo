package com.yeogong.demo.admin.batch.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
@Schema(description = "배치 JobInstance 재실행 결과")
public class JobRestartResultDto {

    @Schema(description = "재실행한 JobInstance ID", example = "12")
    private final Long jobInstanceId;

    @Schema(description = "Job 이름", example = "settlementGenerationJob")
    private final String jobName;

    @Schema(description = "이번 재실행으로 새로 생성된 JobExecution ID", example = "46")
    private final Long jobExecutionId;

    public JobRestartResultDto(Long jobInstanceId, String jobName, Long jobExecutionId) {
        this.jobInstanceId = jobInstanceId;
        this.jobName = jobName;
        this.jobExecutionId = jobExecutionId;
    }
}

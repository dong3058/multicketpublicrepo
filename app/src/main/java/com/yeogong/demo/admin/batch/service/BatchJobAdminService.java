package com.yeogong.demo.admin.batch.service;

import com.yeogong.demo.admin.batch.dto.JobInstanceSummaryDto;
import com.yeogong.demo.admin.batch.dto.JobRestartResultDto;
import com.yeogong.demo.admin.batch.repository.BatchJobRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobInstance;
import org.springframework.batch.core.JobParametersInvalidException;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.launch.NoSuchJobException;
import org.springframework.batch.core.launch.NoSuchJobExecutionException;
import org.springframework.batch.core.repository.JobInstanceAlreadyCompleteException;
import org.springframework.batch.core.repository.JobRestartException;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 관리자 콘솔용 배치 Job 조회/재실행.
 *
 * <p>재실행은 반드시 {@link JobOperator#restart(long)}를 통한 <b>JobInstance 재시작</b> 방향으로만
 * 이뤄진다 — 새 JobInstance를 만들어 처음부터 다시 launch하는 게 아니라, 실패한 시도와 같은
 * JobInstance/JobParameters에 새 JobExecution을 이어붙이는 방식이다. 이래야 Spring Batch가
 * ({@code SimpleStepExecutionSplitter}, {@code SimpleJobRepository}를 통해) 이전 실행에서 저장된
 * Job/Step ExecutionContext(파티션 minId/maxId 등)를 그대로 복원해서 쓴다 — 재실행 시 최초 실행과
 * 동일한 환경을 참조하게 하려는 목적이다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BatchJobAdminService {

    private final BatchJobRepository batchJobRepository;
    private final JobExplorer jobExplorer;
    private final JobOperator jobOperator;

    public List<JobInstanceSummaryDto> findAllJobInstances() {
        return batchJobRepository.findLatestExecutionPerInstance();
    }

    /** COMPLETED가 아닌(=아직 정상 종료되지 않은) JobInstance만 조회한다. */
    public List<JobInstanceSummaryDto> findIncompleteJobInstances() {
        return batchJobRepository.findLatestExecutionPerInstance().stream()
                .filter(dto -> !BatchStatus.COMPLETED.name().equals(dto.getStatus()))
                .toList();
    }

    /**
     * 지정한 JobInstance를 재실행한다.
     *
     * @throws IllegalArgumentException JobInstance가 없거나, 실행 이력이 없거나, 이미 COMPLETED거나,
     *                                   현재 실행 중이라 재실행할 수 없을 때(방어 로직)
     */
    public JobRestartResultDto restart(Long jobInstanceId) {
        JobInstance jobInstance = jobExplorer.getJobInstance(jobInstanceId);
        if (jobInstance == null) {
            throw new IllegalArgumentException("존재하지 않는 JobInstance입니다 — jobInstanceId=" + jobInstanceId);
        }

        JobExecution lastExecution = jobExplorer.getLastJobExecution(jobInstance);
        if (lastExecution == null) {
            throw new IllegalArgumentException("JobExecution 이력이 없어 재실행할 수 없습니다 — jobInstanceId=" + jobInstanceId);
        }

        // 방어 로직 — 이미 COMPLETED 처리된 JobInstance는 재실행 대상이 아니다.
        // JobOperator#restart도 내부적으로 같은 체크를 하지만(JobInstanceAlreadyCompleteException),
        // 호출부에서 먼저 명확한 메시지로 막아 관리자가 원인을 바로 알 수 있게 한다.
        if (lastExecution.getStatus() == BatchStatus.COMPLETED) {
            throw new IllegalArgumentException("이미 완료(COMPLETED)된 JobInstance는 재실행할 수 없습니다 — jobInstanceId="
                    + jobInstanceId + ", jobName=" + jobInstance.getJobName());
        }
        if (lastExecution.isRunning()) {
            throw new IllegalArgumentException("현재 실행 중인 JobInstance는 재실행할 수 없습니다 — jobInstanceId="
                    + jobInstanceId + ", status=" + lastExecution.getStatus());
        }

        try {
            Long newExecutionId = jobOperator.restart(lastExecution.getId());
            log.info("[BatchJobAdmin] JobInstance 재실행 — jobInstanceId={}, jobName={}, 이전 jobExecutionId={}, 새 jobExecutionId={}",
                    jobInstanceId, jobInstance.getJobName(), lastExecution.getId(), newExecutionId);
            return new JobRestartResultDto(jobInstanceId, jobInstance.getJobName(), newExecutionId);
        } catch (JobInstanceAlreadyCompleteException | NoSuchJobExecutionException | NoSuchJobException
                 | JobRestartException | JobParametersInvalidException e) {
            throw new IllegalArgumentException("배치 재실행에 실패했습니다 — jobInstanceId=" + jobInstanceId
                    + ", reason=" + e.getMessage(), e);
        }
    }
}

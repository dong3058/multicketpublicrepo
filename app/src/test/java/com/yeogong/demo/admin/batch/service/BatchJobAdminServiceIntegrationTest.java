package com.yeogong.demo.admin.batch.service;

import com.yeogong.demo.admin.batch.dto.JobInstanceSummaryDto;
import com.yeogong.demo.admin.batch.dto.JobRestartResultDto;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 실제 스프링 컨텍스트(JobRepository/JobExplorer/JobOperator가 진짜로 빈 주입되는지) + 로컬
 * Postgres(batch_job_instance 등 배치 메타테이블)를 대상으로 관리자 배치 재실행 API의 핵심 경로를
 * 끝까지 검증한다. mock으로는 "restart가 실제로 같은 JobInstance에 새 JobExecution을 이어붙여
 * 완료 상태까지 만드는지"를 확인할 수 없다 — {@link BatchJobAdminServiceTest}의 mock 기반 테스트는
 * 방어 로직(guard) 분기만 검증한다.
 *
 * 이 테스트 전용 Job({@code batchRestartTestJob})은 최초 실행은 실패하고 재실행 시에는 성공하도록
 * 만든 더미 Job이다 — kopisFetchJob 등 실제 운영 Job은 외부 API 호출이 섞여 있어 재실행 배선 검증
 * 목적에는 맞지 않는다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(BatchJobAdminServiceIntegrationTest.TestBatchJobConfig.class)
class BatchJobAdminServiceIntegrationTest {

    // AutoCompleteRedisService의 @PostConstruct(uploadAutoCompleteData)가 기동 시 performance/oversea_performance
    // 테이블을 즉시 조회하는데, 이 두 리포지토리를 mock 처리하지 않으면 Hibernate ddl-auto(create-drop) 스키마
    // 생성과 빈 초기화 순서에 따라 "relation does not exist"로 기동 자체가 실패할 수 있다(배치 재실행 검증과
    // 무관한 기존 이슈 — AutoCompleteRedisIntegrationTest도 같은 이유로 이 두 리포지토리를 mock 처리한다).
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private JobLauncher jobLauncher;
    @Autowired private JobExplorer jobExplorer;
    @Autowired private BatchJobAdminService batchJobAdminService;
    @Autowired @Qualifier("batchRestartTestJob") private Job batchRestartTestJob;
    @Autowired private TestBatchJobConfig.FlakyTasklet flakyTasklet;

    @BeforeEach
    void resetTasklet() {
        flakyTasklet.reset();
    }

    @Test
    @DisplayName("최초 실행이 실패한 JobInstance를 관리자 API로 재실행하면 같은 JobInstance에 새 JobExecution이 붙어 COMPLETED된다")
    void restart_resumesFailedJobInstance_andCompletes() throws Exception {
        JobExecution firstExecution = jobLauncher.run(batchRestartTestJob, uniqueParameters());
        assertThat(firstExecution.getStatus()).isEqualTo(BatchStatus.FAILED);
        Long jobInstanceId = firstExecution.getJobInstance().getInstanceId();

        JobRestartResultDto result = batchJobAdminService.restart(jobInstanceId);

        assertThat(result.getJobInstanceId()).isEqualTo(jobInstanceId);
        assertThat(result.getJobName()).isEqualTo("batchRestartTestJob");
        assertThat(result.getJobExecutionId()).isNotEqualTo(firstExecution.getId());

        JobExecution restartedExecution = jobExplorer.getJobExecution(result.getJobExecutionId());
        assertThat(restartedExecution.getStatus()).isEqualTo(BatchStatus.COMPLETED);

        List<JobInstanceSummaryDto> incomplete = batchJobAdminService.findIncompleteJobInstances();
        assertThat(incomplete).noneMatch(dto -> dto.getJobInstanceId().equals(jobInstanceId));

        List<JobInstanceSummaryDto> all = batchJobAdminService.findAllJobInstances();
        assertThat(all)
                .filteredOn(dto -> dto.getJobInstanceId().equals(jobInstanceId))
                .singleElement()
                .satisfies(dto -> assertThat(dto.getStatus()).isEqualTo("COMPLETED"));
    }

    @Test
    @DisplayName("실행 중 하나였던 JobInstance는 재실행 전까지 findIncompleteJobInstances에 FAILED로 잡힌다")
    void findIncompleteJobInstances_showsFailedInstanceBeforeRestart() throws Exception {
        JobExecution firstExecution = jobLauncher.run(batchRestartTestJob, uniqueParameters());
        Long jobInstanceId = firstExecution.getJobInstance().getInstanceId();

        List<JobInstanceSummaryDto> incomplete = batchJobAdminService.findIncompleteJobInstances();

        assertThat(incomplete)
                .filteredOn(dto -> dto.getJobInstanceId().equals(jobInstanceId))
                .singleElement()
                .satisfies(dto -> assertThat(dto.getStatus()).isEqualTo("FAILED"));
    }

    @Test
    @DisplayName("이미 COMPLETED된 JobInstance를 다시 재실행하려 하면 IllegalArgumentException")
    void restart_onAlreadyCompletedInstance_throws() throws Exception {
        JobExecution firstExecution = jobLauncher.run(batchRestartTestJob, uniqueParameters());
        Long jobInstanceId = firstExecution.getJobInstance().getInstanceId();
        batchJobAdminService.restart(jobInstanceId);

        assertThatThrownBy(() -> batchJobAdminService.restart(jobInstanceId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("이미 완료(COMPLETED)");
    }

    @Test
    @DisplayName("존재하지 않는 jobInstanceId로 호출하면 IllegalArgumentException")
    void restart_unknownInstanceId_throws() {
        assertThatThrownBy(() -> batchJobAdminService.restart(Long.MAX_VALUE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("존재하지 않는 JobInstance");
    }

    private JobParameters uniqueParameters() {
        return new JobParametersBuilder()
                .addLong("runId", System.nanoTime())
                .toJobParameters();
    }

    @TestConfiguration
    static class TestBatchJobConfig {

        @Bean
        public FlakyTasklet flakyTasklet() {
            return new FlakyTasklet();
        }

        @Bean
        public Step batchRestartTestStep(JobRepository jobRepository, PlatformTransactionManager transactionManager,
                                          FlakyTasklet flakyTasklet) {
            return new StepBuilder("batchRestartTestStep", jobRepository)
                    .tasklet(flakyTasklet, transactionManager)
                    .build();
        }

        @Bean
        public Job batchRestartTestJob(JobRepository jobRepository, Step batchRestartTestStep) {
            return new JobBuilder("batchRestartTestJob", jobRepository)
                    .start(batchRestartTestStep)
                    .build();
        }

        /** 최초 실행(attempts==0)은 실패하고, 재실행(같은 JobInstance)부터는 성공하는 테스트 전용 Tasklet. */
        static class FlakyTasklet implements Tasklet {
            private final AtomicInteger attempts = new AtomicInteger(0);

            void reset() {
                attempts.set(0);
            }

            @Override
            public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
                if (attempts.getAndIncrement() == 0) {
                    throw new IllegalStateException("의도적 실패 — 최초 실행에서만 실패하도록 만든 테스트 전용 예외");
                }
                return RepeatStatus.FINISHED;
            }
        }
    }
}

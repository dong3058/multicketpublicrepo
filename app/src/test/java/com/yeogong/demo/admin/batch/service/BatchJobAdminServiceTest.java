package com.yeogong.demo.admin.batch.service;

import com.yeogong.demo.admin.batch.dto.JobRestartResultDto;
import com.yeogong.demo.admin.batch.repository.BatchJobRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobInstance;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.launch.NoSuchJobException;
import org.springframework.batch.core.repository.JobRestartException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * JobExplorer/JobOperator를 mock으로 걷어낸 방어 로직(guard) 단위 테스트.
 * 실제 JobExplorer/JobOperator 배선(스프링 컨텍스트 + 실제 Postgres 배치 메타테이블) 검증은
 * {@link BatchJobAdminServiceIntegrationTest}에서 한다.
 */
@ExtendWith(MockitoExtension.class)
class BatchJobAdminServiceTest {

    @Mock private BatchJobRepository batchJobRepository;
    @Mock private JobExplorer jobExplorer;
    @Mock private JobOperator jobOperator;

    @InjectMocks private BatchJobAdminService batchJobAdminService;

    @Test
    @DisplayName("존재하지 않는 jobInstanceId면 IllegalArgumentException")
    void restart_jobInstanceNotFound_throws() throws Exception {
        when(jobExplorer.getJobInstance(999L)).thenReturn(null);

        assertThatThrownBy(() -> batchJobAdminService.restart(999L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("존재하지 않는 JobInstance");

        verify(jobOperator, never()).restart(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    @DisplayName("JobExecution 이력이 없으면 IllegalArgumentException")
    void restart_noExecutionHistory_throws() {
        JobInstance jobInstance = mock(JobInstance.class);
        when(jobExplorer.getJobInstance(1L)).thenReturn(jobInstance);
        when(jobExplorer.getLastJobExecution(jobInstance)).thenReturn(null);

        assertThatThrownBy(() -> batchJobAdminService.restart(1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JobExecution 이력이 없어");
    }

    @Test
    @DisplayName("이미 COMPLETED된 JobInstance는 재실행 대상이 아니다")
    void restart_alreadyCompleted_throws() throws Exception {
        JobInstance jobInstance = mock(JobInstance.class);
        when(jobInstance.getJobName()).thenReturn("testJob");
        JobExecution lastExecution = mock(JobExecution.class);
        when(lastExecution.getStatus()).thenReturn(BatchStatus.COMPLETED);
        when(jobExplorer.getJobInstance(2L)).thenReturn(jobInstance);
        when(jobExplorer.getLastJobExecution(jobInstance)).thenReturn(lastExecution);

        assertThatThrownBy(() -> batchJobAdminService.restart(2L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("이미 완료(COMPLETED)");

        verify(jobOperator, never()).restart(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    @DisplayName("현재 실행 중인 JobInstance는 재실행할 수 없다")
    void restart_currentlyRunning_throws() {
        JobInstance jobInstance = mock(JobInstance.class);
        JobExecution lastExecution = mock(JobExecution.class);
        when(lastExecution.getStatus()).thenReturn(BatchStatus.STARTED);
        when(lastExecution.isRunning()).thenReturn(true);
        when(jobExplorer.getJobInstance(3L)).thenReturn(jobInstance);
        when(jobExplorer.getLastJobExecution(jobInstance)).thenReturn(lastExecution);

        assertThatThrownBy(() -> batchJobAdminService.restart(3L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("현재 실행 중인");
    }

    @Test
    @DisplayName("FAILED 상태의 JobInstance는 JobOperator#restart로 위임되고 결과 DTO를 반환한다")
    void restart_failedInstance_delegatesToJobOperator() throws Exception {
        JobInstance jobInstance = mock(JobInstance.class);
        when(jobInstance.getJobName()).thenReturn("testJob");
        JobExecution lastExecution = mock(JobExecution.class);
        when(lastExecution.getStatus()).thenReturn(BatchStatus.FAILED);
        when(lastExecution.isRunning()).thenReturn(false);
        when(lastExecution.getId()).thenReturn(10L);
        when(jobExplorer.getJobInstance(4L)).thenReturn(jobInstance);
        when(jobExplorer.getLastJobExecution(jobInstance)).thenReturn(lastExecution);
        when(jobOperator.restart(10L)).thenReturn(11L);

        JobRestartResultDto result = batchJobAdminService.restart(4L);

        verify(jobOperator).restart(eq(10L));
        org.assertj.core.api.Assertions.assertThat(result.getJobInstanceId()).isEqualTo(4L);
        org.assertj.core.api.Assertions.assertThat(result.getJobName()).isEqualTo("testJob");
        org.assertj.core.api.Assertions.assertThat(result.getJobExecutionId()).isEqualTo(11L);
    }

    @Test
    @DisplayName("JobOperator#restart가 체크 예외를 던지면 IllegalArgumentException으로 감싼다")
    void restart_jobOperatorThrowsCheckedException_wrapsAsIllegalArgumentException() throws Exception {
        JobInstance jobInstance = mock(JobInstance.class);
        JobExecution lastExecution = mock(JobExecution.class);
        when(lastExecution.getStatus()).thenReturn(BatchStatus.FAILED);
        when(lastExecution.isRunning()).thenReturn(false);
        when(lastExecution.getId()).thenReturn(10L);
        when(jobExplorer.getJobInstance(5L)).thenReturn(jobInstance);
        when(jobExplorer.getLastJobExecution(jobInstance)).thenReturn(lastExecution);
        when(jobOperator.restart(10L)).thenThrow(new NoSuchJobException("no such job"));

        assertThatThrownBy(() -> batchJobAdminService.restart(5L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("배치 재실행에 실패했습니다");
    }
}

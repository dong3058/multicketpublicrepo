package com.yeogong.demo.admin.batch.repository;

import com.yeogong.demo.admin.batch.dto.JobInstanceSummaryDto;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Spring Batch 메타데이터 테이블({@code batch_job_instance}/{@code batch_job_execution},
 * {@code @EnableBatchProcessing(tablePrefix = "batch_")} 기준)을 직접 조회한다. {@code JobExplorer}는
 * job 이름별로만 조회를 지원해 "전체 JobInstance를 최신 실행 상태 기준으로 한 번에" 보여주는 관리자
 * 화면 용도에는 맞지 않아 여기서 직접 SQL로 조회한다. 재실행 자체는 이 리포지토리가 관여하지 않고
 * {@code JobOperator}(공식 API, BatchJobAdminService)에 전적으로 위임한다.
 */
@Repository
@RequiredArgsConstructor
public class BatchJobRepository {

    /**
     * JobInstance마다 가장 최근 JobExecution 한 건만 뽑는다({@code ROW_NUMBER}로 create_time 기준
     * 최신순 정렬 후 1건) — job_execution_id를 2차 정렬 기준으로 둬 create_time이 같은 극단적인
     * 경우에도 결과가 결정적이도록 한다.
     */
    private static final String FIND_LATEST_EXECUTION_PER_INSTANCE_SQL = """
            SELECT job_instance_id, job_name, job_execution_id, status, start_time, end_time
            FROM (
                SELECT bji.job_instance_id  AS job_instance_id,
                       bji.job_name         AS job_name,
                       bje.job_execution_id AS job_execution_id,
                       bje.status           AS status,
                       bje.start_time       AS start_time,
                       bje.end_time         AS end_time,
                       ROW_NUMBER() OVER (
                           PARTITION BY bji.job_instance_id
                           ORDER BY bje.create_time DESC, bje.job_execution_id DESC
                       ) AS rn
                FROM batch_job_instance bji
                JOIN batch_job_execution bje ON bje.job_instance_id = bji.job_instance_id
            ) latest
            WHERE rn = 1
            ORDER BY start_time DESC NULLS LAST
            """;

    private final JdbcTemplate jdbcTemplate;

    /** 전체 JobInstance를 최신 JobExecution 상태 기준으로 조회한다(실행 이력 전체가 아님). */
    public List<JobInstanceSummaryDto> findLatestExecutionPerInstance() {
        return jdbcTemplate.query(FIND_LATEST_EXECUTION_PER_INSTANCE_SQL, (rs, rowNum) -> new JobInstanceSummaryDto(
                rs.getLong("job_instance_id"),
                rs.getString("job_name"),
                rs.getString("status"),
                rs.getLong("job_execution_id"),
                rs.getObject("start_time", LocalDateTime.class),
                rs.getObject("end_time", LocalDateTime.class)
        ));
    }
}

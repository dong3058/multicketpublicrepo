package com.yeogong.demo.settlement.repository;

import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.SettlementBulkInsertRow;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 정산 자동 배치 전용 벌크 INSERT — 회차(후보)마다 Hibernate 엔티티를 하나씩 저장하는 대신, 단일
 * 다중 VALUES {@code INSERT ... RETURNING id}로 한 번에 적재하고 생성된 id를 그대로 돌려받는다.
 *
 * <p>PortOne 전송 MQ 발행에는 새로 생성된 id 목록이면 충분하고 어느 id가 어느 후보 행이었는지는
 * 필요 없으므로, {@code RETURNING}이 돌려주는 순서가 입력 순서와 같다는 보장에 기대지 않는다.</p>
 *
 * <p>{@code create_date}/{@code update_date}는 {@link com.yeogong.demo.util.jwt.BaseTime}의
 * {@code @CreatedDate}/{@code @LastModifiedDate}가 JPA 라이프사이클 콜백(AuditingEntityListener)으로만
 * 동작해 순수 JDBC 경로에서는 채워지지 않으므로 여기서 직접 채운다.</p>
 *
 * <p>여러 행이 하나의 SQL 문으로 묶이는 만큼 전부-아니면-전무(all-or-nothing)다 — 회차 하나가
 * 제약 위반 등으로 실패하면 이번 배치의 나머지 회차도 함께 롤백된다. 정산 후보는 settled_at이 비어 있는
 * 회차에서만 나오므로 실패 가능성은 낮고, 실패하더라도 그 회차는 settled_at이 채워지지 않아 다음날 배치가
 * 같은 조건으로 다시 시도한다.</p>
 */
@Repository
@RequiredArgsConstructor
public class SettlementJdbcRepository {

    private static final String INSERT_ROW_PLACEHOLDER = "(?,?,?,?,?,?,?,?,?,?,?,?,?,0)";

    private final JdbcTemplate jdbcTemplate;

    // 별도 트랜잭션을 걸지 않는다 — 유일한 호출 경로가 정산 배치 Writer(SettlementChunkWriter)라 Spring
    // Batch 청크 트랜잭션(같은 transactionManager)에 그대로 합류한다. 청크가 롤백되면 이 INSERT도 함께
    // 롤백되는 게 맞다 — 예전처럼 REQUIRES_NEW로 먼저 커밋해 두면, Writer 예외 후 faultTolerant 스캔이
    // 같은 청크를 다시 쓸 때 이미 커밋된 row와 uq_settlement_performance_ticket_date가 충돌한다.
    public List<Long> bulkInsert(List<SettlementBulkInsertRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }

        // status는 배치로 새로 만드는 정산이므로 항상 'PENDING' 리터럴로 고정한다 —
        // SettlementBulkInsertRow에 필드를 추가할 필요가 없다. version(Settlement의 낙관적 락)도 새 row의
        // 초기값 0을 플레이스홀더 안에 리터럴로 고정한다.
        String sql = "INSERT INTO settlement " +
                "(performance_id, ticket_date_id, enable_date, member_id, settlement_amount, settlement_date, " +
                " total_success_amount, total_cancel_amount, fee_rate, final_amount, " +
                " status, create_date, update_date, version) VALUES " +
                rows.stream().map(row -> INSERT_ROW_PLACEHOLDER).collect(Collectors.joining(",")) +
                " RETURNING id";

        LocalDateTime now = LocalDateTime.now();

        return jdbcTemplate.query(sql, ps -> {
            int idx = 1;
            for (SettlementBulkInsertRow row : rows) {
                ps.setLong(idx++, row.performanceId());
                ps.setLong(idx++, row.ticketDateId());
                ps.setTimestamp(idx++, Timestamp.valueOf(row.enableDate()));
                ps.setLong(idx++, row.creatorId());
                ps.setLong(idx++, row.settlementAmount());
                ps.setDate(idx++, Date.valueOf(row.settlementDate()));
                ps.setLong(idx++, row.totalSuccessAmount());
                ps.setLong(idx++, row.totalCancelAmount());
                ps.setBigDecimal(idx++, row.feeRate());
                ps.setLong(idx++, row.finalAmount());
                ps.setString(idx++, SettlementStatus.PENDING.name());
                ps.setTimestamp(idx++, Timestamp.valueOf(now));
                ps.setTimestamp(idx++, Timestamp.valueOf(now));
            }
        }, (rs, rowNum) -> rs.getLong("id"));
    }
}

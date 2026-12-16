package com.yeogong.demo.ticket.repository;

import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class TicketInfoJdbcRepository {

    private static final String BULK_INSERT_SQL =
            "INSERT INTO ticket_info (performance_id, season_id, ticket_type, price, deleted) VALUES (?, ?, ?, ?, false)";

    private final JdbcTemplate jdbcTemplate;

    public void bulkInsert(Long performanceId, Long seasonId, List<TicketInfoRequest> ticketInfos) {
        jdbcTemplate.batchUpdate(BULK_INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                TicketInfoRequest req = ticketInfos.get(i);
                ps.setLong(1, performanceId);
                ps.setLong(2, seasonId);
                ps.setString(3, req.getTicketType().name());
                ps.setLong(4, req.getPrice());
            }

            @Override
            public int getBatchSize() {
                return ticketInfos.size();
            }
        });
    }
}

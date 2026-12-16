package com.yeogong.demo.ticket.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class TicketDateJdbcRepository {

    private static final String BULK_INSERT_SQL =
            "INSERT INTO ticket_date (performance_id, season_id, enable_date, amount_left, deleted) VALUES (?, ?, ?, ?, false)";

    private final JdbcTemplate jdbcTemplate;

    public void bulkInsert(Long performanceId, Long seasonId, List<LocalDateTime> enableDates, Long amount) {
        jdbcTemplate.batchUpdate(BULK_INSERT_SQL, enableDates, enableDates.size(),
                (PreparedStatement ps, LocalDateTime date) -> {
                    ps.setLong(1, performanceId);
                    ps.setLong(2, seasonId);
                    ps.setTimestamp(3, Timestamp.valueOf(date));
                    ps.setLong(4, amount);
                });
    }
}

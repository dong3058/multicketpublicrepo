package com.yeogong.demo.userlog.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.UserLog;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class UserLogJdbcRepository {

    // genres/meta_data는 Postgres native json 컬럼이다(001-baseline.sql). JPA 경로는
    // @JdbcTypeCode(SqlTypes.JSON)이 varchar 바인딩을 대신 처리해주지만, 여기는 raw JDBC라 그 보호가
    // 없다 — ps.setString()으로 그냥 바인딩하면 파라미터가 character varying으로 전송되어
    // "column ... is of type json but expression is of type character varying"로 INSERT 자체가
    // 거부된다(OrderMemberSnapshot.genres에서와 동일한 문제, OrderMemberSnapshotJsonPersistenceTest
    // 참고). PGobject 의존성을 새로 추가하는 대신 SQL에서 명시적으로 ::json 캐스트한다.
    private static final String BULK_INSERT_SQL =
            "INSERT INTO user_log (age, gender, region, genres, action_type, ref_type, ref_id, act_at, device_type, meta_data) "
                    + "VALUES (?, ?, ?, ?::json, ?, ?, ?, ?, ?, ?::json)";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public void bulkInsert(List<UserLog> userLogs) {
        if (userLogs.isEmpty()) return;

        jdbcTemplate.batchUpdate(BULK_INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                UserLog userLog = userLogs.get(i);
                ps.setObject(1, userLog.getAge());
                ps.setString(2, userLog.getGender() != null ? userLog.getGender().name() : null);
                ps.setString(3, userLog.getRegion() != null ? userLog.getRegion().name() : null);
                try {
                    ps.setString(4, userLog.getGenres() != null
                            ? objectMapper.writeValueAsString(userLog.getGenres()) : null);
                } catch (Exception e) {
                    ps.setString(4, null);
                }
                ps.setString(5, userLog.getActionType() != null ? userLog.getActionType().name() : null);
                ps.setString(6, userLog.getRefType() != null ? userLog.getRefType().name() : null);
                ps.setObject(7, userLog.getRefId());
                ps.setTimestamp(8, userLog.getActAt() != null ? Timestamp.valueOf(userLog.getActAt()) : null);
                ps.setString(9, userLog.getDeviceType() != null ? userLog.getDeviceType().name() : null);
                try {
                    ps.setString(10, userLog.getMetaData() != null
                            ? objectMapper.writeValueAsString(userLog.getMetaData()) : null);
                } catch (Exception e) {
                    ps.setString(10, null);
                }
            }

            @Override
            public int getBatchSize() {
                return userLogs.size();
            }
        });
    }
}

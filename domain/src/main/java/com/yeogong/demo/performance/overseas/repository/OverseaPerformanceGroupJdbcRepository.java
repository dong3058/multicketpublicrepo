package com.yeogong.demo.performance.overseas.repository;

import com.yeogong.demo.performance.overseas.domain.OverseaGroupKeyType;
import com.yeogong.demo.performance.overseas.domain.OverseaGroupSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;

/**
 * Ticketmaster 수집 배치의 묶음 단계에서 묶음·회차를 JDBC로 일괄 저장하기 위한 전용 리포지토리. 묶음 재계산은 파티션별로
 * 돌기 때문에 바꾸는 컬럼만 골라 UPDATE한다 — 엔티티 전체를 저장하면 다른 파티션이 같은 행의 다른 컬럼
 * (merged_into_group_id)을 고친 값을 덮을 수 있다.
 */
@Repository
@RequiredArgsConstructor
public class OverseaPerformanceGroupJdbcRepository {

    private static final String FIND_MISSING_GROUP_KEYS_SQL = """
            SELECT DISTINCT o.group_key
            FROM oversea_performance o
            WHERE o.group_key IS NOT NULL
              AND NOT EXISTS (SELECT 1 FROM oversea_performance_group g WHERE g.group_key = o.group_key)
            """;

    // 이미 묶음이 있는 키는 위 조회에서 빠진다. 같은 키를 동시에 만들 일도 없지만(묶음 생성 Step은 하나), 재시작 등으로
    // 이미 있으면 건너뛴다 — 기존 묶음의 id·카드 값은 여기서 바뀌지 않는다.
    private static final String INSERT_GROUP_SQL = """
            INSERT INTO oversea_performance_group (group_key, key_type, event_count, create_date, update_date)
            VALUES (?, ?, 0, now(), now())
            ON CONFLICT (group_key) DO NOTHING
            """;

    private static final String UPDATE_CARD_SQL = """
            UPDATE oversea_performance_group
            SET ticketmaster_id = ?, name = ?, genre_id = ?, url = ?, image_url = ?,
                venue_name = ?, city = ?, country = ?, country_tag = ?,
                start_date = ?, end_date = ?, sales_start_date = ?, sales_end_date = ?,
                event_count = ?, update_date = now()
            WHERE id = ?
            """;

    private static final String ASSIGN_GROUP_SQL = "UPDATE oversea_performance SET group_id = ? WHERE id = ?";

    private static final String MARK_MERGED_SQL =
            "UPDATE oversea_performance_group SET merged_into_group_id = ? WHERE id = ?";

    private final JdbcTemplate jdbcTemplate;

    /** 회차의 group_key 중 아직 묶음이 없는 것을 한 번에 만든다. 만든 묶음 수를 돌려준다. */
    public int insertMissingGroups() {
        List<String> keys = jdbcTemplate.queryForList(FIND_MISSING_GROUP_KEYS_SQL, String.class);
        if (keys.isEmpty()) return 0;
        jdbcTemplate.batchUpdate(INSERT_GROUP_SQL, keys, keys.size(), (PreparedStatement ps, String key) -> {
            ps.setString(1, key);
            ps.setString(2, OverseaGroupKeyType.of(key).name());
        });
        return keys.size();
    }

    /** 카드 값을 저장한다. */
    public void updateCards(List<GroupCard> cards) {
        if (cards.isEmpty()) return;
        jdbcTemplate.batchUpdate(UPDATE_CARD_SQL, cards, cards.size(), (PreparedStatement ps, GroupCard card) -> {
            OverseaGroupSnapshot s = card.snapshot();
            ps.setString(1, s.ticketmasterId());
            ps.setString(2, s.name());
            ps.setString(3, s.genreId());
            ps.setString(4, s.url());
            ps.setString(5, s.imageUrl());
            ps.setString(6, s.venueName());
            ps.setString(7, s.city());
            ps.setString(8, s.country() != null ? s.country().name() : null);
            ps.setString(9, s.countryTag() != null ? s.countryTag().name() : null);
            ps.setObject(10, s.startDate(), Types.DATE);
            ps.setObject(11, s.endDate(), Types.DATE);
            ps.setObject(12, s.salesStartDate(), Types.TIMESTAMP);
            ps.setObject(13, s.salesEndDate(), Types.TIMESTAMP);
            ps.setInt(14, s.eventCount());
            ps.setLong(15, card.groupId());
        });
    }

    /** (회차 id → 묶음 id) 연결. */
    public void assignGroups(List<IdPair> eventToGroup) {
        batchPairs(ASSIGN_GROUP_SQL, eventToGroup);
    }

    /** (옛 묶음 id → 옮겨간 묶음 id) 표시. */
    public void markMerged(List<IdPair> oldToNewGroup) {
        batchPairs(MARK_MERGED_SQL, oldToNewGroup);
    }

    private void batchPairs(String sql, List<IdPair> pairs) {
        if (pairs.isEmpty()) return;
        jdbcTemplate.batchUpdate(sql, pairs, pairs.size(), (PreparedStatement ps, IdPair pair) -> setPair(ps, pair));
    }

    // SET 값이 두 번째(to), WHERE 키가 첫 번째(from)다.
    private static void setPair(PreparedStatement ps, IdPair pair) throws SQLException {
        ps.setLong(1, pair.to());
        ps.setLong(2, pair.from());
    }

    public record GroupCard(long groupId, OverseaGroupSnapshot snapshot) {
    }

    public record IdPair(long from, long to) {
    }
}

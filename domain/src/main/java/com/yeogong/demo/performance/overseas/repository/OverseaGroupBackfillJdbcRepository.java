package com.yeogong.demo.performance.overseas.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 공연 묶음 백필(overseaGroupBackfillJob) 전용 JDBC 리포지토리. 묶음이 생기기 전에 저장된 회차·즐겨찾기를 묶음 구조로
 * 옮긴다. 바꾸는 컬럼만 UPDATE한다 — 수집 Job이 같은 회차의 다른 컬럼(group_id, url 등)을 동시에 고쳐도 덮지 않는다.
 */
@Repository
@RequiredArgsConstructor
public class OverseaGroupBackfillJdbcRepository {

    private static final String NEEDS_BACKFILL_SQL = """
            SELECT EXISTS (SELECT 1 FROM oversea_performance WHERE group_key IS NULL OR group_id IS NULL)
                OR EXISTS (SELECT 1 FROM oversea_performance o
                           JOIN oversea_performance_group g ON g.id = o.group_id
                           WHERE o.group_key_synced_at IS NULL AND g.key_type = 'EVENT')
                OR EXISTS (SELECT 1 FROM favorite f
                           JOIN oversea_performance e ON e.id = f.ref_id
                           WHERE f.performance_type = 'OVERSEA'
                             AND NOT EXISTS (SELECT 1 FROM oversea_performance_group g WHERE g.id = f.ref_id))
            """;

    private static final String FIND_EVENTS_WITHOUT_KEY_SQL = """
            SELECT id, attraction_id, venue_id, name, ticketmaster_id
            FROM oversea_performance
            WHERE group_key IS NULL AND id > ?
            ORDER BY id
            LIMIT ?
            """;

    private static final String UPDATE_GROUP_KEY_SQL = "UPDATE oversea_performance SET group_key = ? WHERE id = ?";

    // 아직 묶음에 연결되지 않은 회차만 연결한다. 이미 연결된 회차의 묶음 이동은 수집 Job의 묶음 재계산이 한다.
    private static final String LINK_UNASSIGNED_SQL = """
            UPDATE oversea_performance e
            SET group_id = g.id
            FROM oversea_performance_group g
            WHERE g.group_key = e.group_key AND e.group_id IS NULL
            """;

    // 옛 즐겨찾기 = ref_id가 회차 id이고 그 값이 어떤 묶음 id도 아닌 것. 100 changelog가 묶음 id를 기존 회차 id보다 큰
    // 값부터 쓰게 해 두어, 새로 찜한 묶음 id와 겹치지 않는다. 바꾼 뒤에는 ref_id가 묶음 id라 다시 걸리지 않는다.
    private static final String LEGACY_FAVORITES_CTE = """
            WITH legacy AS (
                SELECT f.id, f.member_id, e.group_id AS target, f.deleted
                FROM favorite f
                JOIN oversea_performance e ON e.id = f.ref_id
                WHERE f.performance_type = 'OVERSEA'
                  AND e.group_id IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM oversea_performance_group g WHERE g.id = f.ref_id)
            )
            """;

    // 같은 회원의 찜이 같은 묶음으로 모이면(같은 공연의 다른 날짜를 따로 찜했거나 그 묶음을 이미 찜함) 하나만 남긴다
    // (uq_favorite_member_ref). 살아 있는 찜 → 이미 묶음을 가리키던 찜 → id 작은 찜 순으로 남긴다.
    private static final String DELETE_DUPLICATE_FAVORITES_SQL = LEGACY_FAVORITES_CTE + """
            , candidates AS (
                SELECT id, member_id, target, deleted, 1 AS legacy FROM legacy
                UNION ALL
                SELECT f.id, f.member_id, f.ref_id, f.deleted, 0
                FROM favorite f
                WHERE f.performance_type = 'OVERSEA'
                  AND EXISTS (SELECT 1 FROM legacy l WHERE l.member_id = f.member_id AND l.target = f.ref_id)
            ), ranked AS (
                SELECT id, ROW_NUMBER() OVER (PARTITION BY member_id, target ORDER BY deleted, legacy, id) AS rn
                FROM candidates
            )
            DELETE FROM favorite WHERE id IN (SELECT id FROM ranked WHERE rn > 1)
            """;

    private static final String MIGRATE_FAVORITES_SQL = LEGACY_FAVORITES_CTE + """
            UPDATE favorite f
            SET ref_id = l.target
            FROM legacy l
            WHERE f.id = l.id
            """;

    private static final String FIND_EVENT_KEY_TARGETS_SQL = """
            SELECT o.id, o.name, o.ticketmaster_id
            FROM oversea_performance o
            JOIN oversea_performance_group g ON g.id = o.group_id
            WHERE o.group_key_synced_at IS NULL AND g.key_type = 'EVENT' AND o.id > ?
            ORDER BY o.id
            LIMIT ?
            """;

    private static final String UPDATE_RESOLVED_KEY_SQL = """
            UPDATE oversea_performance
            SET attraction_id = ?, venue_id = ?, group_key = ?, group_key_synced_at = ?
            WHERE id = ?
            """;

    private static final String MARK_KEY_CHECKED_SQL =
            "UPDATE oversea_performance SET group_key_synced_at = ? WHERE id = ?";

    private final JdbcTemplate jdbcTemplate;

    /** 키 없는 회차, 묶음에 연결 안 된 회차, EVENT 묶음의 미확인 회차, 옛 즐겨찾기 중 하나라도 있으면 true. */
    public boolean needsBackfill() {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(NEEDS_BACKFILL_SQL, Boolean.class));
    }

    public List<KeySource> findEventsWithoutKey(long lastId, int limit) {
        return jdbcTemplate.query(FIND_EVENTS_WITHOUT_KEY_SQL, (rs, i) -> new KeySource(
                rs.getLong("id"), rs.getString("attraction_id"), rs.getString("venue_id"),
                rs.getString("name"), rs.getString("ticketmaster_id")), lastId, limit);
    }

    public void updateGroupKeys(List<EventKey> keys) {
        if (keys.isEmpty()) return;
        jdbcTemplate.batchUpdate(UPDATE_GROUP_KEY_SQL, keys, keys.size(), (PreparedStatement ps, EventKey k) -> {
            ps.setString(1, k.groupKey());
            ps.setLong(2, k.id());
        });
    }

    /** 묶음에 연결되지 않은 회차를 group_key의 묶음에 연결한다. 연결한 회차 수를 돌려준다. */
    public int linkUnassignedEvents() {
        return jdbcTemplate.update(LINK_UNASSIGNED_SQL);
    }

    /** 옛 즐겨찾기(회차 id)를 그 회차의 묶음 id로 바꾼다. 중복으로 지운 수와 바꾼 수를 돌려준다. */
    public FavoriteMigration migrateLegacyFavorites() {
        int deleted = jdbcTemplate.update(DELETE_DUPLICATE_FAVORITES_SQL);
        int migrated = jdbcTemplate.update(MIGRATE_FAVORITES_SQL);
        return new FavoriteMigration(deleted, migrated);
    }

    public List<EventRef> findEventKeyTargets(long lastId, int limit) {
        return jdbcTemplate.query(FIND_EVENT_KEY_TARGETS_SQL, (rs, i) -> new EventRef(
                rs.getLong("id"), rs.getString("name"), rs.getString("ticketmaster_id")), lastId, limit);
    }

    public void updateResolvedKeys(List<ResolvedKey> keys, LocalDateTime syncedAt) {
        if (keys.isEmpty()) return;
        Timestamp at = Timestamp.valueOf(syncedAt);
        jdbcTemplate.batchUpdate(UPDATE_RESOLVED_KEY_SQL, keys, keys.size(), (PreparedStatement ps, ResolvedKey k) -> {
            ps.setString(1, k.attractionId());
            ps.setString(2, k.venueId());
            ps.setString(3, k.groupKey());
            ps.setTimestamp(4, at);
            ps.setLong(5, k.id());
        });
    }

    /** 상세 API에 없는 회차 등 키를 바꾸지 않고 확인만 끝낸 회차를 표시한다. */
    public void markKeyChecked(List<Long> eventIds, LocalDateTime syncedAt) {
        if (eventIds.isEmpty()) return;
        Timestamp at = Timestamp.valueOf(syncedAt);
        jdbcTemplate.batchUpdate(MARK_KEY_CHECKED_SQL, eventIds, eventIds.size(), (PreparedStatement ps, Long id) -> {
            ps.setTimestamp(1, at);
            ps.setLong(2, id);
        });
    }

    public record KeySource(long id, String attractionId, String venueId, String name, String ticketmasterId) {
    }

    public record EventKey(long id, String groupKey) {
    }

    public record EventRef(long id, String name, String ticketmasterId) {
    }

    public record ResolvedKey(long id, String attractionId, String venueId, String groupKey) {
    }

    public record FavoriteMigration(int deletedDuplicates, int migrated) {
    }
}

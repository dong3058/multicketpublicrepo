package com.yeogong.demo.performance.overseas.repository;

import com.yeogong.demo.performance.overseas.dto.TicketmasterEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.util.Arrays;
import java.util.List;

/**
 * Ticketmaster 배치({@code TicketmasterFetchTasklet})에서 해외 공연 회차를 JDBC로 일괄 저장하기 위한 전용 리포지토리.
 * 목록 단계는 신규 회차만 넣고 상세 정보는 별도 Step인 {@code TicketmasterDetailItemProcessor}가 채운다. 이미 있는
 * 회차는 묶음 기준(attraction/venue id)만 갱신한다 — 예전 수집분은 이 값이 없어 1회차 묶음으로 남아 있기 때문이다.
 */
@Repository
@RequiredArgsConstructor
public class OverseaPerformanceJdbcRepository {

    private static final String BULK_INSERT_SQL = """
            INSERT INTO oversea_performance (ticketmaster_id, name, segment_id, genre_id, url, image_url,
                                             attraction_id, venue_id, group_key)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    // 값이 같으면 건드리지 않아 update_date와 묶음 재계산이 불필요하게 흔들리지 않게 한다.
    private static final String UPDATE_GROUPING_SQL = """
            UPDATE oversea_performance
            SET attraction_id = ?, venue_id = ?, group_key = ?, url = ?
            WHERE ticketmaster_id = ?
              AND (group_key IS DISTINCT FROM ? OR url IS DISTINCT FROM ?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public void bulkInsert(List<TicketmasterEvent> events) {
        jdbcTemplate.batchUpdate(BULK_INSERT_SQL, events, events.size(),
                (PreparedStatement ps, TicketmasterEvent event) -> {
                    ps.setString(1, event.getId());
                    ps.setString(2, event.getName());
                    ps.setString(3, event.getPrimarySegmentId());
                    ps.setString(4, event.getPrimaryGenreId());
                    ps.setString(5, event.getUrl());
                    ps.setString(6, event.getFirstImageUrl());
                    ps.setString(7, event.getFirstAttractionId());
                    ps.setString(8, event.getFirstVenueId());
                    ps.setString(9, event.getGroupKey());
                });
    }

    /** 이미 저장된 회차의 묶음 기준과 예매 링크를 최신 목록 응답으로 맞춘다. 실제로 바뀐 행 수를 돌려준다. */
    public int updateGrouping(List<TicketmasterEvent> events) {
        int[][] counts = jdbcTemplate.batchUpdate(UPDATE_GROUPING_SQL, events, events.size(),
                (PreparedStatement ps, TicketmasterEvent event) -> {
                    ps.setString(1, event.getFirstAttractionId());
                    ps.setString(2, event.getFirstVenueId());
                    ps.setString(3, event.getGroupKey());
                    ps.setString(4, event.getUrl());
                    ps.setString(5, event.getId());
                    ps.setString(6, event.getGroupKey());
                    ps.setString(7, event.getUrl());
                });
        return Arrays.stream(counts).flatMapToInt(Arrays::stream).map(c -> Math.max(c, 0)).sum();
    }
}

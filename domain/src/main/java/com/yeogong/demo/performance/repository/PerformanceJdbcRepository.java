package com.yeogong.demo.performance.repository;

import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.KopisPerformanceItem;
import com.yeogong.demo.performance.dto.Region;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * KOPIS 배치({@code KopisFetchTasklet})에서 신규 공연을 JDBC로 bulk insert하기 위한 전용 리포지토리.
 * 기존 공연 갱신은 JPA 관리 엔티티 dirty-checking에 맡기고(같은 트랜잭션 안에서 조회한 엔티티라
 * 명시적 save 없이 커밋 시점에 자동 반영됨), 신규 공연만 이 클래스로 직접 insert한다.
 *
 * <p>나머지 컬럼(runTime/ageLimit/synopsis 등)은 KOPIS 목록 API가 애초에 채워주지 않아 JPA insert
 * 경로에서도 항상 null이었다 — 여기 없는 컬럼은 DB 기본값(deleted/is_open_run/is_dae_hak_ro=false,
 * detail_image_urls='{}')이거나 nullable이라 생략해도 동일한 결과다.</p>
 */
@Repository
@RequiredArgsConstructor
public class PerformanceJdbcRepository {

    private static final DateTimeFormatter KOPIS_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy.MM.dd");

    private static final String BULK_INSERT_SQL = """
            INSERT INTO performance
                (kopis_id, title, venue_name, start_date, end_date, ticket_open_date, area, region, is_open_run, poster_url, synced_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public void bulkInsert(List<KopisPerformanceItem> items, LocalDateTime syncedAt) {
        Timestamp syncedAtTimestamp = Timestamp.valueOf(syncedAt);

        jdbcTemplate.batchUpdate(BULK_INSERT_SQL, items, items.size(),
                (PreparedStatement ps, KopisPerformanceItem item) -> {
                    Area area = Area.resolveFromKoreanName(item.getArea());
                    Region region = Region.from(area);
                    Timestamp startDate = toTimestamp(item.getStartDate());

                    ps.setString(1, item.getId());
                    ps.setString(2, item.getTitle());
                    ps.setString(3, item.getVenueName());
                    ps.setTimestamp(4, startDate);
                    ps.setTimestamp(5, toTimestamp(item.getEndDate()));
                    // ticket_open_date는 DB 제약상 NOT NULL. KOPIS가 "예매 가능 일자"를 따로 안 주므로
                    // KopisPerformanceItem.toEntity()와 동일하게 start_date로 대체하고, start_date조차
                    // 없으면 now()로 채운다(마이그레이션 067의 레거시 데이터 백필과 동일한 방어 규칙).
                    ps.setTimestamp(6, startDate != null ? startDate : Timestamp.valueOf(LocalDateTime.now()));
                    ps.setString(7, area.name());
                    ps.setString(8, region.name());
                    ps.setBoolean(9, "Y".equalsIgnoreCase(item.getOpenRun()));
                    ps.setString(10, item.getPosterUrl());
                    ps.setTimestamp(11, syncedAtTimestamp);
                });
    }

    private Timestamp toTimestamp(String kopisDate) {
        if (kopisDate == null || kopisDate.isBlank()) return null;
        return Timestamp.valueOf(LocalDate.parse(kopisDate, KOPIS_DATE_FORMAT).atStartOfDay());
    }
}

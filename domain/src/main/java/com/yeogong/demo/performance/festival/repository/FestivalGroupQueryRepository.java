package com.yeogong.demo.performance.festival.repository;

import com.querydsl.core.Tuple;
import com.querydsl.core.types.ConstructorExpression;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.genre.QGenreAssociation;
import com.yeogong.demo.performance.QPerformance;
import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import com.yeogong.demo.performance.festival.domain.QFestivalGroup;
import com.yeogong.demo.performance.festival.dto.FestivalPerformancePageResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceRow;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class FestivalGroupQueryRepository {

    private final JPAQueryFactory queryFactory;
    private final JdbcTemplate jdbcTemplate;

    private static final QPerformance performance = QPerformance.performance;
    private static final QFestivalGroup festivalGroup = QFestivalGroup.festivalGroup;

    /** 묶음 재계산 대상 — {@code since} 이후 시작하는 삭제되지 않은 축제(FESTIVAL 장르) 공연. */
    public List<FestivalPerformanceRow> findFestivalPerformances(LocalDateTime since) {
        return queryFactory
                .select(festivalPerformanceRow())
                .from(performance)
                .where(performance.deleted.isFalse(),
                        performance.start_date.goe(since),
                        isFestival())
                .fetch();
    }

    /** 소속 변경 대상 — 삭제되지 않은 축제(FESTIVAL 장르) 공연 한 건. */
    public Optional<FestivalPerformanceRow> findFestivalPerformance(Long performanceId) {
        return Optional.ofNullable(queryFactory
                .select(festivalPerformanceRow())
                .from(performance)
                .where(performance.id.eq(performanceId),
                        performance.deleted.isFalse(),
                        isFestival())
                .fetchOne());
    }

    public List<FestivalPerformanceRow> findFestivalPerformancesByGroupId(Long groupId) {
        return queryFactory
                .select(festivalPerformanceRow())
                .from(performance)
                .where(performance.festivalGroupId.eq(groupId),
                        performance.deleted.isFalse(),
                        isFestival())
                .fetch();
    }

    /** 사용자 목록 — 숨기지 않았고, 공연이 있으며, 마지막 종료일이 오늘 이후인 묶음 전체. 시작일 순. */
    public List<FestivalGroup> findVisibleGroups(LocalDate today) {
        return queryFactory.selectFrom(festivalGroup)
                .where(festivalGroup.hidden.isFalse(),
                        festivalGroup.performanceCount.gt(0),
                        festivalGroup.endDate.goe(today.atStartOfDay()))
                .orderBy(festivalGroup.startDate.asc(), festivalGroup.id.asc())
                .fetch();
    }

    /** 관리자 목록 — 숨긴 카드도 포함하고, 공연이 없는 카드(합쳐서 비운 카드 포함)는 뺀다. 최근 생성순(id 내림차순) 커서. */
    public List<FestivalGroup> findAdminGroups(Long cursorId, int limit) {
        return queryFactory.selectFrom(festivalGroup)
                .where(festivalGroup.performanceCount.gt(0),
                        cursorId != null ? festivalGroup.id.lt(cursorId) : null)
                .orderBy(festivalGroup.id.desc())
                .limit(limit)
                .fetch();
    }

    /**
     * 카드 안 공연 — 종료되지 않은 공연만 (시작 일시, id) 순 커서. 공연중은 시작일이 오늘 이하, 공연예정은 내일 이후라
     * 시작 일시 순이 곧 "공연중 → 공연예정, 각각 시작일 순"이다.
     */
    public FestivalPerformancePageResponse findGroupPerformances(Long groupId, LocalDate today,
                                                                 LocalDateTime cursorStartAt, Long cursorId, int size) {
        List<Tuple> rows = queryFactory
                .select(performance.id, performance.title, performance.venue_name, performance.start_date,
                        performance.end_date, performance.posterUrl)
                .from(performance)
                .where(performance.festivalGroupId.eq(groupId),
                        performance.deleted.isFalse(),
                        performance.end_date.isNull().or(performance.end_date.goe(today.atStartOfDay())),
                        afterCursor(cursorStartAt, cursorId))
                .orderBy(performance.start_date.asc(), performance.id.asc())
                .limit(size + 1L)
                .fetch();

        boolean hasNext = rows.size() > size;
        List<Tuple> page = hasNext ? rows.subList(0, size) : rows;
        List<FestivalPerformanceResponse> items = page.stream()
                .map(t -> FestivalPerformanceResponse.of(t.get(performance.id), t.get(performance.title),
                        t.get(performance.venue_name), t.get(performance.start_date), t.get(performance.end_date),
                        t.get(performance.posterUrl), today))
                .toList();
        Tuple last = hasNext ? page.get(page.size() - 1) : null;
        return new FestivalPerformancePageResponse(items, hasNext,
                last != null ? last.get(performance.id) : null,
                last != null ? last.get(performance.start_date) : null);
    }

    private BooleanExpression afterCursor(LocalDateTime cursorStartAt, Long cursorId) {
        if (cursorStartAt == null || cursorId == null) {
            return null;
        }
        return performance.start_date.gt(cursorStartAt)
                .or(performance.start_date.eq(cursorStartAt).and(performance.id.gt(cursorId)));
    }

    /**
     * 재계산 결과로 공연별 묶음 연결을 한 번에 바꾼다. 값이 null이면 연결을 끊는다. 재계산이 공연을 읽은 뒤 관리자가
     * 소속을 정한 공연은 건너뛴다 — 관리자 변경을 배치가 덮어쓰지 않게 한다.
     */
    public void updateFestivalGroupIds(Map<Long, Long> groupIdByPerformanceId) {
        List<Object[]> args = groupIdByPerformanceId.entrySet().stream()
                .map(e -> new Object[]{e.getValue(), e.getKey()})
                .toList();
        jdbcTemplate.batchUpdate(
                "UPDATE performance SET festival_group_id = ? WHERE id = ? AND festival_group_pinned = FALSE", args,
                new int[]{Types.BIGINT, Types.BIGINT});
    }

    /**
     * 관리자 합치기 — {@code fromGroupId} 묶음의 공연을 모두 {@code toGroupId}로 옮기고, {@code titleByPerformanceId}에 있는
     * 공연은 공연명도 바꾼다. 공연명은 아직 {@code fromGroupId}에 있는 공연만 바꿔, 읽은 뒤 다른 요청이 다른 카드로 옮긴
     * 공연의 이름을 이 카드 기준으로 덮어쓰지 않게 한다. 소속 이동은 삭제·장르 해제된 공연까지 묶음 전체를 옮긴다.
     */
    public int moveGroupPerformances(Long fromGroupId, Long toGroupId, Map<Long, String> titleByPerformanceId) {
        if (!titleByPerformanceId.isEmpty()) {
            List<Object[]> args = titleByPerformanceId.entrySet().stream()
                    .map(e -> new Object[]{e.getValue(), e.getKey(), fromGroupId})
                    .toList();
            jdbcTemplate.batchUpdate(
                    "UPDATE performance SET title = ? WHERE id = ? AND festival_group_id = ?", args,
                    new int[]{Types.VARCHAR, Types.BIGINT, Types.BIGINT});
        }
        return jdbcTemplate.update("""
                UPDATE performance
                   SET festival_group_id = ?,
                       festival_group_pinned = TRUE
                 WHERE festival_group_id = ?
                """, toGroupId, fromGroupId);
    }

    /**
     * 공연 한 건을 {@code toGroupId}로 옮기고 공연명을 {@code title}로 바꾼다. 읽은 뒤 다른 요청·배치가 소속을 바꿨으면
     * 0을 돌려준다 — 서비스가 재계산한 묶음과 실제 이동이 어긋나지 않게 지금 묶음이 {@code expectedGroupId}일 때만 바꾼다.
     */
    public int movePerformance(Long performanceId, Long expectedGroupId, Long toGroupId, String title) {
        return jdbcTemplate.update("""
                UPDATE performance
                   SET festival_group_id = ?,
                       title = ?,
                       festival_group_pinned = TRUE
                 WHERE id = ?
                   AND festival_group_id IS NOT DISTINCT FROM ?
                """, new Object[]{toGroupId, title, performanceId, expectedGroupId},
                new int[]{Types.BIGINT, Types.VARCHAR, Types.BIGINT, Types.BIGINT});
    }

    private static ConstructorExpression<FestivalPerformanceRow> festivalPerformanceRow() {
        return Projections.constructor(FestivalPerformanceRow.class,
                performance.id, performance.title, performance.start_date, performance.end_date,
                performance.posterUrl, performance.festivalGroupId, performance.festivalGroupPinned);
    }

    private BooleanExpression isFestival() {
        QGenreAssociation festivalAssoc = new QGenreAssociation("festivalAssoc");
        return JPAExpressions.selectOne()
                .from(festivalAssoc)
                .where(festivalAssoc.performance.eq(performance),
                        festivalAssoc.blocked.isFalse(),
                        festivalAssoc.genre.genreType.eq(GenreType.FESTIVAL))
                .exists();
    }
}

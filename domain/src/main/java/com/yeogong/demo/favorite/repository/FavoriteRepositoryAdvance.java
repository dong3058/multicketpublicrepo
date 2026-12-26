package com.yeogong.demo.favorite.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.Tuple;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.dto.FavoriteCursorResponse;
import com.yeogong.demo.favorite.dto.FavoriteItemDto;
import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.genre.QGenreAssociation;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.entity.QPerformanceSeason;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.ticket.entity.QTicketDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.yeogong.demo.favorite.QFavorite.favorite;
import static com.yeogong.demo.performance.QPerformance.performance;
import static com.yeogong.demo.performance.overseas.domain.QOverseaPerformanceGroup.overseaPerformanceGroup;

@Repository
@RequiredArgsConstructor
public class FavoriteRepositoryAdvance {

    private static final int PAGE_SIZE = 10;
    private static final QTicketDate ticketDate = QTicketDate.ticketDate;

    private final JPAQueryFactory queryFactory;

    /** 국내 공연 즐겨찾기 — genre/region은 둘 다 선택이며 지정된 것만 AND로 적용된다. favoriteId 최신순 cursor 페이징. */
    @Transactional(readOnly = true)
    public FavoriteCursorResponse getFavoritesForPerformance(Long memberId, GenreType genre, Region region, Long cursorId) {
        BooleanBuilder where = new BooleanBuilder()
                .and(favorite.member.id.eq(memberId))
                .and(favorite.deleted.isFalse())
                .and(favorite.performanceType.eq(PerformanceType.PERFORMANCE))
                .and(performance.deleted.isFalse())
                .and(CollectedGenrePolicy.notHiddenKopis(performance));
        if (region != null) {
            where.and(performance.region.eq(region));
        }
        // 비수집 장르 필터는 적용하지 않는다(CollectedGenrePolicy).
        if (genre != null && !CollectedGenrePolicy.isNonCollected(genre)) {
            QGenreAssociation qAssoc = QGenreAssociation.genreAssociation;
            where.and(JPAExpressions.selectOne()
                    .from(qAssoc)
                    .where(qAssoc.performance.eq(performance)
                            .and(qAssoc.blocked.isFalse())
                            .and(qAssoc.genre.genreType.eq(genre)))
                    .exists());
        }
        if (cursorId != null) {
            where.and(favorite.id.lt(cursorId));
        }

        List<Tuple> rows = queryFactory.select(favorite.id, performance)
                .from(favorite)
                .join(performance).on(favorite.refId.eq(performance.id))
                .where(where)
                .orderBy(favorite.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        Map<Long, LocalDateTime> nextSessionByPerformanceId = findNextSessionDates(
                rows.stream().map(t -> t.get(performance).getId()).toList());

        return toResponse(rows,
                t -> FavoriteItemDto.from(t.get(favorite.id), t.get(performance),
                        nextSessionByPerformanceId.get(t.get(performance).getId())),
                CollectedGenrePolicy.isNonCollected(genre) ? null : genre, region, null);
    }

    /** 페이지에 담긴 공연들의 "가장 가까운 예정 회차" 시작 일시를 한 번의 IN 쿼리로 배치 조회한다. */
    private Map<Long, LocalDateTime> findNextSessionDates(List<Long> performanceIds) {
        if (performanceIds.isEmpty()) {
            return Map.of();
        }
        QPerformanceSeason season = QPerformanceSeason.performanceSeason;
        return queryFactory.select(season.performance.id, ticketDate.enableDate.min())
                .from(ticketDate)
                .join(ticketDate.season, season)
                .where(season.performance.id.in(performanceIds)
                        .and(ticketDate.deleted.isFalse())
                        .and(ticketDate.enableDate.goe(LocalDateTime.now())))
                .groupBy(season.performance.id)
                .fetch().stream()
                .collect(Collectors.toMap(
                        t -> t.get(season.performance.id),
                        t -> t.get(ticketDate.enableDate.min())));
    }

    /**
     * 해외 공연 즐겨찾기 — refId는 공연 묶음(OverseaPerformanceGroup) id다. countryTag는 선택이며 지정 시에만
     * 적용된다. favoriteId 최신순 cursor 페이징.
     */
    @Transactional(readOnly = true)
    public FavoriteCursorResponse getFavoritesForOversea(Long memberId, CountryTag countryTag, Long cursorId) {
        BooleanBuilder where = new BooleanBuilder()
                .and(favorite.member.id.eq(memberId))
                .and(favorite.deleted.isFalse())
                .and(favorite.performanceType.eq(PerformanceType.OVERSEA));
        if (countryTag != null) {
            where.and(overseaPerformanceGroup.countryTag.eq(countryTag));
        }
        if (cursorId != null) {
            where.and(favorite.id.lt(cursorId));
        }

        List<Tuple> rows = queryFactory.select(favorite.id, overseaPerformanceGroup)
                .from(favorite)
                .join(overseaPerformanceGroup).on(favorite.refId.eq(overseaPerformanceGroup.id))
                .where(where)
                .orderBy(favorite.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        return toResponse(rows, t -> FavoriteItemDto.from(t.get(favorite.id), t.get(overseaPerformanceGroup)),
                null, null, countryTag);
    }

    /**
     * 일반 공연 목록/상세 조회 응답에 isFavorite을 붙이기 위한 배치 조회 — 회원 하나가 여러 refId
     * 중 어떤 걸 찜했는지 한 번의 IN 쿼리로 확인한다. 비로그인(memberId=null)이면 쿼리 없이 빈
     * Set을 즉시 반환한다.
     */
    @Transactional(readOnly = true)
    public Set<Long> findFavoritedRefIds(Long memberId, PerformanceType type, Collection<Long> refIds) {
        if (memberId == null || refIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(queryFactory.select(favorite.refId)
                .from(favorite)
                .where(favorite.member.id.eq(memberId)
                        .and(favorite.performanceType.eq(type))
                        .and(favorite.refId.in(refIds))
                        .and(favorite.deleted.isFalse()))
                .fetch());
    }

    /** 상세 조회 1건용 — {@link #findFavoritedRefIds}의 단건 버전. */
    @Transactional(readOnly = true)
    public boolean isFavorited(Long memberId, PerformanceType type, Long refId) {
        if (memberId == null) {
            return false;
        }
        return queryFactory.selectOne()
                .from(favorite)
                .where(favorite.member.id.eq(memberId)
                        .and(favorite.performanceType.eq(type))
                        .and(favorite.refId.eq(refId))
                        .and(favorite.deleted.isFalse()))
                .fetchFirst() != null;
    }

    private <T> FavoriteCursorResponse toResponse(List<T> rows, Function<T, FavoriteItemDto> mapper,
                                                   GenreType appliedGenre, Region appliedRegion, CountryTag appliedCountryTag) {
        boolean hasNext = rows.size() > PAGE_SIZE;
        List<FavoriteItemDto> items = (hasNext ? rows.subList(0, PAGE_SIZE) : rows).stream()
                .map(mapper)
                .toList();
        return new FavoriteCursorResponse(items, hasNext, appliedGenre, appliedRegion, appliedCountryTag);
    }

    /** 회원 탈퇴 시 그 회원의 찜을 이미 soft-delete된 행까지 포함해 행째 지운다(member FK가 걸려 있다). */
    @Transactional
    public void deleteAllByMemberId(Long memberId) {
        queryFactory.delete(favorite)
                .where(favorite.member.id.eq(memberId))
                .execute();
    }

    /** 국내 공연 삭제 시 그 공연을 가리키는 즐겨찾기만 정리한다(OVERSEA는 refId 체계가 달라 무관). */
    @Transactional
    public void softDeleteAllByPerformanceId(Long performanceId) {
        queryFactory.update(favorite)
                .set(favorite.deleted, true)
                .where(favorite.refId.eq(performanceId)
                        .and(favorite.performanceType.eq(PerformanceType.PERFORMANCE))
                        .and(favorite.deleted.isFalse()))
                .execute();
    }
}

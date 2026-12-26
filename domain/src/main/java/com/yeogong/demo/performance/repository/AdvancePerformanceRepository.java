package com.yeogong.demo.performance.repository;

import com.yeogong.demo.exception.ResourceNotFoundException;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.Tuple;
import com.querydsl.core.types.OrderSpecifier;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;

import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.creator.dto.CreatorPerformanceDto;
import com.yeogong.demo.creator.CreatorPerformanceFilter;
import com.yeogong.demo.creator.dto.CreatorPerformanceResponse;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.QFavorite;
import com.yeogong.demo.performance.dto.PerformanceDetailLiveRows;
import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.genre.QGenreAssociation;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.PerformanceSort;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.dto.reponse.AutoCompleteResponse;
import com.yeogong.demo.performance.dto.reponse.ImminentPerformanceResponse;
import com.yeogong.demo.performance.dto.reponse.MainBannerPerformanceDto;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.entity.QPerformanceSeason;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import com.yeogong.demo.ticket.dto.TicketDateRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.yeogong.demo.performance.QPerformance.performance;
import static com.yeogong.demo.ticket.entity.QTicketDate.ticketDate;

@RequiredArgsConstructor
@Repository
public class AdvancePerformanceRepository {
    private final PerformanceRepository performanceRepository;
    private final JPAQueryFactory jpaQueryFactory;
    private final BlockRepositoryAdvance blockRepositoryAdvance;

    public List<Long> getMaxMinId(LocalDateTime syncedAt) {
        // 집계 함수(max/min)만 select하면 groupBy 없이도 결과가 항상 1행(Tuple)으로 온다.
        // 예전 코드는 fetch()로 1행짜리 리스트를 받아 IntStream.range(0, data.size())로 돌았는데,
        // 행이 1개뿐이라 idx는 0 한 번만 돌고 data.get(0).get(0, ...)만 읽어 max값만 담기고
        // min값(같은 행의 index 1)은 절대 담기지 않았다. fetchOne()으로 그 행 하나를 받아
        // 두 컬럼(index 0=max, index 1=min)을 각각 꺼내는 것으로 고친다.
        Tuple data = jpaQueryFactory.select(performance.id.max(), performance.id.min())
                .from(performance)
                .where(performance.syncedAt.goe(syncedAt))
                .fetchOne();
        return Arrays.asList(data.get(0, Long.class), data.get(1, Long.class));
    }

    public List<Long> getData(Long startId, Long endId, LocalDateTime syncedAt) {
        return jpaQueryFactory.select(performance.id)
                .from(performance)
                .where(performance.id.goe(startId).and(performance.id.loe(endId))
                        .and(performance.syncedAt.goe(syncedAt)))
                .orderBy(performance.id.asc())
                .fetch();
    }

    /** 공개 화면에 보여도 되는 공연인지 — 삭제 표시가 없고, 비수집 장르만 가진 KOPIS 공연이 아닌 공연만. */
    public boolean isVisible(Long id) {
        return jpaQueryFactory.selectOne()
                .from(performance)
                .where(performance.id.eq(id)
                        .and(performance.deleted.isFalse())
                        .and(CollectedGenrePolicy.notHiddenKopis(performance)))
                .fetchFirst() != null;
    }

    /**
     * 공개 상세 화면용 — {@link #isVisible}과 같은 노출 조건으로 공연을 찾으면서 삭제되지 않은 회차를 LEFT JOIN해
     * 한 번에 읽는다(예전에는 노출 여부 확인과 회차 조회가 SQL 2번, 커넥션 획득도 2번이었다). 로그인 회원이면
     * 즐겨찾기도 같은 쿼리에 LEFT JOIN해 별도 즐겨찾기 조회를 없앤다({@link #favoriteJoinCondition}).
     * 결과 행이 없으면 보여 줄 수 없는 공연이라 empty, 회차가 없는 공연·시즌은 회차 컬럼이 null인 행이라 걸러 낸다.
     * 회차 순서는 {@code TicketDatePort.findByPerformanceIdAndDeletedFalseOrderByEnableDateDesc}와 같다.
     */
    public Optional<PerformanceDetailLiveRows> findVisibleDetailLiveRows(Long id, Long memberId) {
        QFavorite fav = QFavorite.favorite;
        QPerformanceSeason season = QPerformanceSeason.performanceSeason;
        boolean withFavorite = memberId != null;
        com.querydsl.jpa.impl.JPAQuery<Tuple> query = withFavorite
                ? jpaQueryFactory.select(ticketDate.id, ticketDate.season.id, ticketDate.enableDate, ticketDate.amountLeft, fav.id)
                        .from(performance)
                        .leftJoin(fav).on(favoriteJoinCondition(fav, memberId))
                : jpaQueryFactory.select(ticketDate.id, ticketDate.season.id, ticketDate.enableDate, ticketDate.amountLeft)
                        .from(performance);
        List<Tuple> rows = query
                .leftJoin(season).on(season.performance.eq(performance))
                .leftJoin(ticketDate).on(ticketDate.season.eq(season)
                        .and(ticketDate.deleted.isFalse()))
                .where(performance.id.eq(id)
                        .and(performance.deleted.isFalse())
                        .and(CollectedGenrePolicy.notHiddenKopis(performance)))
                .orderBy(ticketDate.enableDate.desc())
                .fetch();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        // 즐겨찾기는 (회원, 대상, 종류) 유니크라 공연당 최대 1행 — 회차 행마다 같은 값이 반복될 뿐이다.
        boolean favorite = withFavorite && rows.get(0).get(fav.id) != null;
        List<TicketDateRow> ticketDates = rows.stream()
                .filter(row -> row.get(ticketDate.id) != null)
                .map(row -> new TicketDateRow(row.get(ticketDate.id), row.get(ticketDate.season.id),
                        row.get(ticketDate.enableDate), row.get(ticketDate.amountLeft)))
                .toList();
        return Optional.of(new PerformanceDetailLiveRows(ticketDates, favorite));
    }

    /**
     * 즐겨찾기 LEFT JOIN 조건 — 조건을 전부 ON에 둬야 즐겨찾기하지 않은 공연도 남는다(WHERE에 두면 INNER JOIN과
     * 같아진다). {@code (member_id, ref_id, performance_type)} 유니크 제약(uq_favorite_member_ref)이 있어 공연당
     * 붙는 행이 최대 1개라 목록의 limit·커서 계산에 영향이 없다.
     */
    private static com.querydsl.core.types.Predicate favoriteJoinCondition(QFavorite fav, Long memberId) {
        return fav.refId.eq(performance.id)
                .and(fav.member.id.eq(memberId))
                .and(fav.performanceType.eq(PerformanceType.PERFORMANCE))
                .and(fav.deleted.isFalse());
    }

    public Performance findPerformanceById(Long id) {
        return performanceRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("없는 공연입니다"));
    }

    @Transactional(readOnly = true)
    public ResponsePerformanceDto getPerformances(PerformancePageRequest req, Long memberId) {
        PerformanceSort sort = req.getSort() != null ? req.getSort() : PerformanceSort.IMMINENT;
        List<ListRow> rows = selectListRows(memberId)
                .where(buildFilter(req, memberId))
                .orderBy(listOrder(sort))
                .limit(11)
                .fetch()
                .stream().map(t -> ListRow.of(t, memberId)).toList();

        boolean hasNext = rows.size() > 10;
        List<ListRow> page = hasNext ? rows.subList(0, 10) : rows;
        ListRow last = page.isEmpty() ? null : page.get(page.size() - 1);

        return new ResponsePerformanceDto(
                toListDtos(page),
                hasNext,
                req.getKeyword(), CollectedGenrePolicy.isNonCollected(req.getGenre()) ? null : req.getGenre(),
                req.getRegion(), req.getIsOpenRun(), req.getPrice(),
                req.getStartDate(), req.getEndDate())
                .withCursor(last != null ? last.id() : null,
                        last != null ? last.startDate() : null,
                        last != null ? last.priceOrZero() : null,
                        sort);
    }

    /**
     * 공개 목록 응답에 필요한 공연 컬럼만 담은 한 줄. 예전에는 {@code select(performance)}로 엔티티 전체를 읽어,
     * 목록에서 쓰지 않는 TEXT·배열 컬럼과 EAGER 컬렉션(crewInfos)까지 매 요청 따로 조회했다(장르 연결·장르까지
     * 요청 1건에 SQL 4번). 지금은 이 컬럼만 읽고 장르는 {@link #findGenres}로 한 번에 붙여 SQL 2번이다.
     */
    private record ListRow(Long id, String title, String venueName, LocalDateTime startDate, LocalDateTime endDate,
                           Integer ageLimit, String posterUrl, String kopisId, LocalDateTime ticketOpenDate, Long price,
                           boolean favorite) {

        /** memberId가 있으면 {@link #selectListRows}가 즐겨찾기 id까지 select했으므로 그 값으로 즐겨찾기 여부를 정한다. */
        static ListRow of(Tuple t, Long memberId) {
            return new ListRow(t.get(performance.id), t.get(performance.title), t.get(performance.venue_name),
                    t.get(performance.start_date), t.get(performance.end_date), t.get(performance.ageLimit),
                    t.get(performance.posterUrl), t.get(performance.kopisId), t.get(performance.ticketOpenDate),
                    t.get(performance.price),
                    memberId != null && t.get(QFavorite.favorite.id) != null);
        }

        long priceOrZero() {
            return price != null ? price : 0L;
        }
    }

    /**
     * 목록 컬럼 select. 로그인 회원이면 즐겨찾기를 LEFT JOIN해 즐겨찾기 id까지 같이 읽는다 — 예전에는 페이지 공연 id로
     * 즐겨찾기를 따로 조회해(findFavoritedRefIds) 로그인 목록이 SQL 3번이었다. 비로그인이면 JOIN을 붙이지 않는다.
     */
    private com.querydsl.jpa.impl.JPAQuery<Tuple> selectListRows(Long memberId) {
        if (memberId == null) {
            return jpaQueryFactory.select(performance.id, performance.title, performance.venue_name,
                            performance.start_date, performance.end_date, performance.ageLimit, performance.posterUrl,
                            performance.kopisId, performance.ticketOpenDate, performance.price)
                    .from(performance);
        }
        QFavorite fav = QFavorite.favorite;
        return jpaQueryFactory.select(performance.id, performance.title, performance.venue_name,
                        performance.start_date, performance.end_date, performance.ageLimit, performance.posterUrl,
                        performance.kopisId, performance.ticketOpenDate, performance.price, fav.id)
                .from(performance)
                .leftJoin(fav).on(favoriteJoinCondition(fav, memberId));
    }

    /** 목록 한 페이지를 응답 DTO로 — 장르(차단되지 않은 연결만)를 공연 id 목록으로 한 번 조회해 붙인다. 즐겨찾기는 목록 쿼리에서 이미 읽었다. */
    private List<PerformanceListDto> toListDtos(List<ListRow> page) {
        List<Long> ids = page.stream().map(ListRow::id).toList();
        Map<Long, List<GenreType>> genresById = findGenres(ids, true);
        return page.stream()
                .map(row -> PerformanceListDto.of(row.id(), row.title(), row.venueName(), row.startDate(),
                        row.endDate(), row.ageLimit(), row.posterUrl(), genresById.getOrDefault(row.id(), List.of()),
                        row.kopisId() != null, row.favorite(), row.ticketOpenDate()))
                .toList();
    }

    /**
     * 공연별 장르를 페이지 단위 SQL 한 번으로 조회한다. 순서는 연결이 만들어진 순서(id)다.
     * onlyVisible이면 {@link CollectedGenrePolicy#visibleGenres}와 같은 규칙(차단되지 않은 연결만) — 공개 목록용,
     * 아니면 차단 여부와 무관하게 전부 — 창작자 본인 목록용({@code CreatorPerformanceDto.from}과 같은 규칙).
     */
    private Map<Long, List<GenreType>> findGenres(List<Long> performanceIds, boolean onlyVisible) {
        if (performanceIds.isEmpty()) {
            return Map.of();
        }
        QGenreAssociation ga = QGenreAssociation.genreAssociation;
        Map<Long, List<GenreType>> result = new LinkedHashMap<>();
        jpaQueryFactory.select(ga.performance.id, ga.genre.genreType)
                .from(ga)
                .where(ga.performance.id.in(performanceIds).and(onlyVisible ? ga.blocked.isFalse() : null))
                .orderBy(ga.id.asc())
                .fetch()
                .forEach(t -> result.computeIfAbsent(t.get(ga.performance.id), id -> new java.util.ArrayList<>())
                        .add(t.get(ga.genre.genreType)));
        return result;
    }

    /** 정렬 기준별 ORDER BY — 전부 id를 마지막 키로 둬 동점에서도 순서가 고정되고, 키셋 커서와 짝이 맞는다. */
    private OrderSpecifier<?>[] listOrder(PerformanceSort sort) {
        return switch (sort) {
            case LATEST -> new OrderSpecifier<?>[]{performance.id.desc()};
            case PRICE_ASC -> new OrderSpecifier<?>[]{priceExpr().asc(), performance.id.asc()};
            default -> new OrderSpecifier<?>[]{performance.start_date.asc(), performance.id.asc()};
        };
    }

    // price는 nullable(KOPIS 등)이라 coalesce로 0원 취급한다 — NULL이 섞이면 가격 커서 비교가 성립하지 않는다.
    private NumberExpression<Long> priceExpr() {
        return performance.price.coalesce(0L);
    }

    /**
     * 정렬 기준별 키셋 커서 조건. 첫 페이지(cursorId==0 또는 필요한 커서 값 없음)는 조건 없음.
     * IMMINENT: (start_date, id) 오름차순 — /imminent와 같은 패턴.
     * LATEST: id 내림차순.
     * PRICE_ASC: (coalesce(price,0), id) 오름차순.
     */
    private BooleanExpression listCursorCondition(PerformancePageRequest req, PerformanceSort sort) {
        Long cursorId = req.getCursorId();
        if (cursorId == null || cursorId == 0L) return null;
        return switch (sort) {
            case LATEST -> performance.id.lt(cursorId);
            case PRICE_ASC -> {
                Long cursorPrice = req.getCursorPrice();
                if (cursorPrice == null) yield null;
                yield priceExpr().gt(cursorPrice)
                        .or(priceExpr().eq(cursorPrice).and(performance.id.gt(cursorId)));
            }
            default -> imminentCursorCondition(cursorId, req.getCursorStartDate());
        };
    }

    private BooleanBuilder buildFilter(PerformancePageRequest req, Long memberId) {
        LocalDateTime now = LocalDateTime.now().toLocalDate().atStartOfDay();
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(listCursorCondition(req, req.getSort() != null ? req.getSort() : PerformanceSort.IMMINENT));
        // 삭제된 공연(창작자 직접 삭제, 창작자 탈퇴)은 공개 목록에 나오지 않는다.
        builder.and(performance.deleted.isFalse());
        // 비수집 장르만 가진 KOPIS 공연은 DB에 남아 있어도 목록에서 가린다(CollectedGenrePolicy).
        builder.and(CollectedGenrePolicy.notHiddenKopis(performance));
        // 로그인 회원이 직접 차단(BlockController)한 공연은 목록에서 제외한다.
        // memberId가 null(비로그인)이면 notBlockedByMember가 null을 반환하고, BooleanBuilder.and(null)은 무시된다.
        builder.and(blockRepositoryAdvance.notBlockedByMember(memberId));

        // isOpenRun 필터
        //   true  → 오픈런만, 종료 안 된 것만 (end_date null 또는 미래)
        //   false → 일반 공연만 (오픈런 제외, 종료 안 된 것만)
        //   null  → 둘 다 포함, 단 종료된 것은 제외
        // 오픈런은 보통 end_date가 null이지만, KOPIS 등 외부 동기화 데이터가 과거 end_date를
        // 잘못 채워 넣는 경우가 있어 "끝났어도 오픈런이라 영원히 노출"되는 걸 막기 위해
        // null이 아니면 반드시 현재(오늘 자정) 이후여야 한다는 조건을 둔다.
        if (Boolean.TRUE.equals(req.getIsOpenRun())) {
            builder.and(performance.isOpenRun.isTrue()).and(notEnded(now));
        } else if (Boolean.FALSE.equals(req.getIsOpenRun())) {
            builder.and(performance.isOpenRun.isFalse())
                   .and(performance.end_date.after(now));
        } else {
            builder.and(notEnded(now));
        }

        if (req.getKeyword() != null) {
            builder.and(performance.title.contains(req.getKeyword())
                    .or(performance.venue_name.contains(req.getKeyword())));
        }
        // 비수집 장르 필터는 적용하지 않는다(CollectedGenrePolicy).
        if (req.getGenre() != null && !CollectedGenrePolicy.isNonCollected(req.getGenre())) {
            QGenreAssociation qAssoc = QGenreAssociation.genreAssociation;
            builder.and(JPAExpressions.selectOne()
                    .from(qAssoc)
                    .where(qAssoc.performance.eq(performance)
                            .and(qAssoc.blocked.isFalse())
                            .and(qAssoc.genre.genreType.eq(req.getGenre())))
                    .exists());
        }
        if (req.getRegion() != null)      builder.and(performance.region.eq(req.getRegion()));
        if (req.getPrice() != null)      builder.and(performance.price.loe(req.getPrice()));
        if (req.getStartDate() != null && req.getEndDate() != null) {
            builder.and(performance.start_date.between(req.getStartDate(), req.getEndDate()));
        } else if (req.getStartDate() != null) {
            builder.and(performance.start_date.goe(req.getStartDate()));
        } else if (req.getEndDate() != null) {
            builder.and(performance.start_date.loe(req.getEndDate()));
        }

        return builder;
    }

    private BooleanExpression notEnded(LocalDateTime now) {
        return performance.end_date.isNull().or(performance.end_date.after(now));
    }

    public List<AutoCompleteData> findAllForAutoComplete() {
        return jpaQueryFactory.select(performance.id, performance.title, performance.venue_name)
                .from(performance)
                .where(performance.deleted.isFalse()
                        .and(CollectedGenrePolicy.notHiddenKopis(performance))
                        .and(notEnded(LocalDateTime.now().toLocalDate().atStartOfDay())))
                .fetch()
                .stream()
                .map(t -> new AutoCompleteData(
                        String.valueOf(t.get(performance.id)),
                        t.get(performance.title) != null ? t.get(performance.title) : "",
                        t.get(performance.venue_name) != null ? t.get(performance.venue_name) : "",
                        PerformanceType.PERFORMANCE
                ))
                .toList();
    }

    public CreatorPerformanceResponse searchByTitle(String title, Long cursorId) {
        List<Performance> performances = jpaQueryFactory.select(performance)
                .from(performance)
                .where(performance.title.contains(title)
                        .and(performance.deleted.isFalse())
                        .and(performance.id.gt(cursorId)))
                .orderBy(performance.id.asc())
                .limit(11)
                .fetch();

        boolean hasNext = performances.size() > 10;
        performances = hasNext ? performances.subList(0, 10) : performances;

        return new CreatorPerformanceResponse(
                performances.stream().map(CreatorPerformanceDto::from).toList(),
                hasNext);
    }

    public CreatorPerformanceResponse getCreatorsPerformances(Long memberId, Long cursorId,
                                                              CreatorPerformanceFilter filter,
                                                              GenreType genre,
                                                              LocalDateTime startDate, LocalDateTime endDate) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(performance.member.id.eq(memberId))
                .and(performance.deleted.isFalse())
                .and(performance.id.gt(cursorId))
                .and(creatorPerformanceFilterCondition(filter, startDate, endDate));

        // 장르 필터를 서버(커서 페이지네이션)에서 적용한다. 기존엔 클라이언트가
        // 목록 전체를 받아 직접 필터링해 커서 페이지네이션과 어긋났다. buildFilter()의 장르 서브쿼리와 동일한 패턴.
        if (genre != null) {
            QGenreAssociation qAssoc = QGenreAssociation.genreAssociation;
            builder.and(JPAExpressions.selectOne()
                    .from(qAssoc)
                    .where(qAssoc.performance.eq(performance)
                            .and(qAssoc.genre.genreType.eq(genre)))
                    .exists());
        }
        // 마이페이지 '곧 시작하는 공연들' 캐러셀 등에서 시작일 기준 범위를 좁히는 용도.
        if (startDate != null && endDate != null) {
            builder.and(performance.start_date.between(startDate, endDate));
        } else if (startDate != null) {
            builder.and(performance.start_date.goe(startDate));
        } else if (endDate != null) {
            builder.and(performance.start_date.loe(endDate));
        }

        // 목록 카드에 쓰는 컬럼만 읽는다 — 엔티티 전체를 읽으면 쓰지 않는 TEXT·배열 컬럼과 EAGER 컬렉션(crewInfos)까지
        // 매번 따로 조회해 요청 1건에 SQL이 4번이었다(장르 연결·장르 포함). 장르는 findGenres로 한 번에 붙여 2번이다.
        List<Tuple> rows = jpaQueryFactory.select(performance.id, performance.title, performance.start_date,
                        performance.end_date, performance.posterUrl, performance.venue_name,
                        performance.createDate, performance.updateDate)
                .from(performance)
                .where(builder)
                .limit(11)
                .orderBy(performance.id.asc())
                .fetch();

        boolean hasNext = rows.size() > 10;
        rows = hasNext ? rows.subList(0, 10) : rows;
        Map<Long, List<GenreType>> genresById = findGenres(rows.stream().map(t -> t.get(performance.id)).toList(), false);

        return new CreatorPerformanceResponse(
                rows.stream().map(t -> CreatorPerformanceDto.builder()
                        .performanceId(t.get(performance.id))
                        .title(t.get(performance.title))
                        .startDate(t.get(performance.start_date))
                        .endDate(t.get(performance.end_date))
                        .posterImageUrl(t.get(performance.posterUrl))
                        .genres(genresById.getOrDefault(t.get(performance.id), List.of()))
                        .venueName(t.get(performance.venue_name))
                        .createDate(t.get(performance.createDate))
                        .updateDate(t.get(performance.updateDate))
                        .build()).toList(),
                hasNext, genre, startDate, endDate);
    }

    /**
     * "진행중"은 end_date가 아직 지나지 않은 공연이다 — 창작자 공연의 end_date는 마지막 시즌 종료일이라
     * 오픈런도 같은 규칙으로 판정한다.
     * 진행예정(UPCOMING)은 start_date가 아직 지나지 않은 공연이며, 진행중의 부분집합이다.
     * startDate/endDate가 주어지면 "현재 시각" 대신 그 값을 기준점으로 판정한다 — endDate는
     * ONGOING/ENDED(종료 여부) 기준점, startDate는 UPCOMING(시작 여부) 기준점이며, 주어지지 않은
     * 쪽은 각각 현재 시각으로 대체한다(둘 다 없으면 기존과 동일하게 항상 현재 시각 기준).
     */
    private BooleanExpression creatorPerformanceFilterCondition(CreatorPerformanceFilter filter,
                                                                  LocalDateTime startDate, LocalDateTime endDate) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime endReference = endDate != null ? endDate : now;
        LocalDateTime startReference = startDate != null ? startDate : now;

        BooleanExpression ongoing = performance.end_date.after(endReference);
        return switch (filter) {
            case ONGOING -> ongoing;
            // 진행예정 = 아직 시작 전.
            case UPCOMING -> performance.start_date.after(startReference);
            case ENDED -> ongoing.not();
        };
    }

    @Transactional(readOnly = true)
    public List<PerformanceListDto> getRecommendPerformance(Member member) {
        // 인증 principal의 Member는 Redis 캐시 복원본이다 — 취향(장르/지역)을 바꾸는 모든 경로가 커밋 직후
        // MemberCacheRefresher로 캐시를 즉시 갱신하므로 DB를 다시 조회하지 않고 이 값으로 추천을 계산한다.
        LocalDateTime now = LocalDateTime.now().toLocalDate().atStartOfDay();

        // 회원 선호 장르 중 비수집 장르는 추천 조건에서 뺀다(해당 KOPIS 공연이 가려지므로 의미가 없다).
        List<GenreType> memberGenreTypes = CollectedGenrePolicy.collectedOnly(member.getGenreAssociations().stream()
                .map(ga -> ga.getGenre().getGenreType())
                .toList());

        BooleanExpression genreCondition = memberGenreTypes.isEmpty() ? null
                : genreSubquery(memberGenreTypes);
        // 사용자 확인 결과 — Area는 KOPIS 원본 데이터 보존용이고, 회원 선호 지역은 Region을 쓴다.
        // performance.area가 아니라 performance.region과 비교하므로, 정확히 같은 시/도가 아니어도
        // 같은 권역이면 추천 대상에 포함된다.
        BooleanExpression regionCondition = member.getRegion() != null
                ? performance.region.eq(member.getRegion()) : null;

        if (genreCondition == null && regionCondition == null) return List.of();

        // 장르/지역 선호가 둘 다 있으면 둘 다 일치해야 추천한다(AND). 둘 중 하나만 설정된 회원은
        // 그 조건 하나로만 판정한다 — 없는 조건과 AND할 수는 없기 때문이다.
        BooleanExpression combined = genreCondition != null && regionCondition != null
                ? genreCondition.and(regionCondition)
                : genreCondition != null ? genreCondition : regionCondition;

        // 공개 목록과 같이 필요한 컬럼만 읽고 장르·즐겨찾기를 페이지 단위로 붙인다(toListDtos) — 엔티티 전체를 읽으면
        // 쓰지 않는 crewInfos(EAGER)·장르 연결·장르까지 따로 조회해 SQL이 5번이었다. 지금은 3번이다.
        List<ListRow> rows = selectListRows(member.getId())
                .where(combined.and(notEnded(now))
                        .and(performance.deleted.isFalse())
                        .and(CollectedGenrePolicy.notHiddenKopis(performance))
                        .and(blockRepositoryAdvance.notBlockedByMember(member.getId())))
                .limit(10)
                .fetch()
                .stream().map(t -> ListRow.of(t, member.getId())).toList();

        return toListDtos(rows);
    }

    // task.md 2번(추가 지시) — 비로그인 사용자는 회원 선호(genre/region)가 없으므로 서울/연극 +
    // 공연 시작일이 D-7 이내(현재~7일 후)인 공연만, 시작일이 가까운 순으로 3건 고정한다.
    private static final Region DEFAULT_RECOMMEND_REGION = Region.SEOUL;
    private static final GenreType DEFAULT_RECOMMEND_GENRE = GenreType.PLAY;
    private static final int DEFAULT_RECOMMEND_LIMIT = 3;
    private static final int DEFAULT_RECOMMEND_WINDOW_DAYS = 7;

    @Transactional(readOnly = true)
    public List<PerformanceListDto> getDefaultRecommendPerformance() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime windowEnd = now.plusDays(DEFAULT_RECOMMEND_WINDOW_DAYS);

        // start_date를 [now, windowEnd]로 좁히면 "아직 종료되지 않음"은 자동으로 함께 보장된다 —
        // 일반 공연은 start_date <= end_date라 시작일이 미래인 이상 종료 전이고, 오픈런은 end_date가
        // 아예 없어 원래도 그 조건이 항상 참이었다. 그래서 이전의 end_date > now OR isOpenRun 필터를
        // 별도로 남길 필요가 없다 — 다만 오픈런 공연은 최초 등록 시점의 start_date가 이미 과거인
        // 경우가 대부분이라, 이 D-7 윈도우에는 최근 개막한 오픈런만 우연히 걸리고 대부분은 자연히
        // 제외된다(의도된 동작 — 이 기본 추천은 "곧 시작하는 공연"을 보여주는 목적이라 이미 오래
        // 진행 중인 오픈런까지 보여줄 이유가 없음).
        List<ListRow> rows = selectListRows(null)
                .where(performance.region.eq(DEFAULT_RECOMMEND_REGION)
                        .and(genreSubquery(List.of(DEFAULT_RECOMMEND_GENRE)))
                        .and(performance.start_date.between(now, windowEnd))
                        .and(performance.deleted.isFalse())
                        .and(CollectedGenrePolicy.notHiddenKopis(performance)))
                .orderBy(performance.start_date.asc())
                .limit(DEFAULT_RECOMMEND_LIMIT)
                .fetch()
                .stream().map(t -> ListRow.of(t, null)).toList();

        // 비로그인이라 즐겨찾기 조회(memberId == null)는 SQL 없이 넘어간다 — 컬럼 + 장르로 SQL 2번.
        return toListDtos(rows);
    }

    private BooleanExpression genreSubquery(List<GenreType> genreTypes) {
        QGenreAssociation qAssoc = QGenreAssociation.genreAssociation;
        return JPAExpressions.selectOne()
                .from(qAssoc)
                .where(qAssoc.performance.eq(performance)
                        .and(qAssoc.blocked.isFalse())
                        .and(qAssoc.genre.genreType.in(genreTypes)))
                .exists();
    }

    // task.md 7·8번 — "공연임박" 목록. region/genre 제한 없이 공연 시작일이 D-7 이내(현재~7일 후)인
    // 전체 공연을 시작일이 가까운 순으로 커서 페이지네이션한다. 정렬 기준이 id가 아니라 start_date라
    // 다른 목록 API처럼 id 단일 비교로는 키셋 페이지네이션이 성립하지 않는다(같은 start_date가 여러
    // 건일 수 있고, id 자체는 start_date 순서와 무관하기 때문) — 그래서 커서를 (cursorId,
    // cursorStartDate) 한 쌍으로 받는다. 응답도 매 페이지 마지막 항목의 (id, start_date)를 그대로
    // 돌려줘서, 클라이언트가 DB를 다시 조회하지 않고 다음 요청에 그 값을 그대로 실어 보내면 된다.
    private static final int IMMINENT_WINDOW_DAYS = 7;

    @Transactional(readOnly = true)
    public ImminentPerformanceResponse getImminentPerformances(Long cursorId, LocalDateTime cursorStartDate, Long memberId) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime windowEnd = now.plusDays(IMMINENT_WINDOW_DAYS);

        List<ListRow> rows = selectListRows(memberId)
                // KOPIS 동기화 데이터는 end_date가 start_date보다 과거로 잘못 들어오는 경우가 있어 종료 조건을 따로 건다.
                // memberId가 null(비로그인)이면 notBlockedByMember가 null을 반환해 차단 조건은 무시된다.
                .where(performance.start_date.between(now, windowEnd)
                        .and(notEnded(now.toLocalDate().atStartOfDay()))
                        .and(performance.deleted.isFalse())
                        .and(CollectedGenrePolicy.notHiddenKopis(performance))
                        .and(blockRepositoryAdvance.notBlockedByMember(memberId))
                        .and(imminentCursorCondition(cursorId, cursorStartDate)))
                .orderBy(performance.start_date.asc(), performance.id.asc())
                .limit(11)
                .fetch()
                .stream().map(t -> ListRow.of(t, memberId)).toList();

        boolean hasNext = rows.size() > 10;
        List<ListRow> page = hasNext ? rows.subList(0, 10) : rows;
        ListRow last = page.isEmpty() ? null : page.get(page.size() - 1);

        return new ImminentPerformanceResponse(
                // 선택적 인증이라 memberId가 null(비로그인)이면 즐겨찾기는 전부 false가 된다.
                toListDtos(page),
                hasNext,
                last != null ? last.id() : null,
                last != null ? last.startDate() : null);
    }

    /**
     * cursorId==0이거나 cursorStartDate가 없으면(초회 요청) 조건 없이 처음부터 조회한다. 그 외에는
     * 요청이 실어 보낸 (cursorId, cursorStartDate)를 그대로 키셋 페이지네이션 조건으로 쓴다 —
     * {@code start_date > cursorStartDate OR (start_date = cursorStartDate AND id > cursorId)},
     * id를 동점 처리(tie-breaker)로 쓰는 표준 패턴. DB를 다시 조회해 커서 성능을 확인할 필요가 없다.
     */
    private BooleanExpression imminentCursorCondition(Long cursorId, LocalDateTime cursorStartDate) {
        if (cursorId == null || cursorId == 0L || cursorStartDate == null) return null;
        return performance.start_date.gt(cursorStartDate)
                .or(performance.start_date.eq(cursorStartDate).and(performance.id.gt(cursorId)));
    }

    /**
     * 메인 배너 후보 — 아직 예매가 열리지 않은(ticketOpenDate가 now 이후) 국내 공연 중 예매 오픈이 가장
     * 이른 순으로 limit건. creatorRegistered가 true면 창작자가 직접 등록한 공연(kopisId 없음)만, false면
     * KOPIS 수집 공연만 조회한다 — 우선순위(창작자 등록 1순위, KOPIS 2순위) 조합은 호출부가 정한다.
     * KOPIS 쪽은 공개 목록과 같은 기준으로 비수집 장르만 걸린 공연을 가린다.
     */
    public List<MainBannerPerformanceDto> findMainBannerCandidates(boolean creatorRegistered,
                                                                    LocalDateTime now, int limit) {
        BooleanExpression source = creatorRegistered
                ? performance.kopisId.isNull()
                : performance.kopisId.isNotNull().and(CollectedGenrePolicy.notHiddenKopis(performance));

        return jpaQueryFactory
                .select(Projections.constructor(MainBannerPerformanceDto.class,
                        performance.id,
                        performance.posterUrl,
                        performance.title,
                        performance.start_date,
                        performance.end_date,
                        performance.venue_name))
                .from(performance)
                .where(performance.deleted.isFalse()
                        .and(source)
                        .and(performance.ticketOpenDate.after(now))
                        .and(notEnded(now)))
                .orderBy(performance.ticketOpenDate.asc(), performance.id.asc())
                .limit(limit)
                .fetch();
    }

}

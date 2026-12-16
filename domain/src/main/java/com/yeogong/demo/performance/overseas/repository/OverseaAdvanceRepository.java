package com.yeogong.demo.performance.overseas.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.domain.QOverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaPerformanceListDto;
import com.yeogong.demo.performance.overseas.dto.OverseaResponseDto;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * 해외 공연 목록·자동완성·국가 집계는 회차가 아니라 카드 묶음(OverseaPerformanceGroup) 단위다 — 같은 공연·같은
 * 공연장의 여러 날짜가 카드 한 장으로 보인다. 응답의 id도 묶음 id이며, 즐겨찾기 refId와 같은 값이다.
 */
@Repository
@RequiredArgsConstructor
public class OverseaAdvanceRepository {

    private final JPAQueryFactory queryFactory;
    private final FavoriteRepositoryAdvance favoriteRepositoryAdvance;

    private static final QOverseaPerformanceGroup oversea = QOverseaPerformanceGroup.overseaPerformanceGroup;

    public OverseaResponseDto getPerformances(OverseaPageRequest req, Long memberId) {
        // 정렬/커서/기간 필터의 startDate는 묶음의 대표 회차(오늘 이후 가장 가까운 회차) 시작일(Ticketmaster dates.start)이다.
        // 묶음 이전처럼 "다음에 볼 수 있는 날짜" 기준으로 정렬·검색된다. 예매 시작일은 별도
        // 컬럼(salesStartDate)이며 목록 정렬·필터에는 쓰지 않는다.
        // task.md 2·3번 — 날짜 필터 유무와 무관하게 항상 startDate 내림차순(최신순)으로 제공하고,
        // id를 동점 처리(tie-breaker)로 쓴다.
        List<OverseaPerformanceGroup> result = queryFactory.selectFrom(oversea)
                .where(buildFilter(req))
                .orderBy(oversea.startDate.desc(), oversea.id.desc())
                .limit(11)
                .fetch();

        boolean hasNext = result.size() > 10;
        List<OverseaPerformanceGroup> page = hasNext ? result.subList(0, 10) : result;
        OverseaPerformanceGroup last = page.isEmpty() ? null : page.get(page.size() - 1);
        Set<Long> favoritedIds = favoriteRepositoryAdvance.findFavoritedRefIds(
                memberId, PerformanceType.OVERSEA, page.stream().map(OverseaPerformanceGroup::getId).toList());

        List<OverseaPerformanceListDto> dtos = page.stream()
                .map(p -> OverseaPerformanceListDto.from(p, favoritedIds.contains(p.getId())))
                .toList();
        return new OverseaResponseDto(dtos, hasNext,
                req.getKeyword(), req.getCountryTag(), req.getStartDate(), req.getEndDate())
                .withCursor(last != null ? last.getId() : null, last != null ? last.getStartDate() : null);
    }

    private BooleanBuilder buildFilter(OverseaPageRequest req) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(dateCursorCondition(req.getCursorId(), req.getCursorStartDate()));
        builder.and(notEndedCondition());

        if (req.getKeyword() != null) {
            // QueryDSL .contains()는 대소문자를 구분하는 LIKE로 변환돼 대소문자가 다르면 매칭이
            // 안 된다. .containsIgnoreCase()는 JPQL에서 lower(컬럼) like lower(패턴)으로 변환되는데,
            // 이러면 idx_oversea_performance_group_name_trgm(평범한 컬럼 기준 GIN) 인덱스를 못 타고
            // Seq Scan으로 떨어진다. 네이티브 ILIKE는 같은 인덱스를 그대로 타면서
            // 대소문자도 구분하지 않으므로 Expressions.booleanTemplate으로 직접 ilike를 쓴다.
            String pattern = "%" + escapeLikePattern(req.getKeyword()) + "%";
            builder.and(Expressions.booleanTemplate("{0} ilike {1}", oversea.name, pattern)
                    .or(Expressions.booleanTemplate("{0} ilike {1}", oversea.city, pattern)));
        }
        if (req.getCountryTag() != null) builder.and(oversea.countryTag.eq(req.getCountryTag()));

        // task.md 3번 — 기간 필터는 OverseaPageRequest.isDateRangeValid()가 둘 다 있거나 둘 다
        // 없는 경우만 통과시키므로, 여기서는 "둘 다 있을 때"만 확인하면 된다.
        if (req.getStartDate() != null && req.getEndDate() != null) {
            builder.and(oversea.startDate.between(req.getStartDate().toLocalDate(), req.getEndDate().toLocalDate()));
        }

        return builder;
    }

    /**
     * 이미 끝난 공연 제외 — 종료일이 오늘 이전이면 뺀다. endDate가 없으면 startDate를 종료일로 본다 — endDate가
     * null인 공연을 전부 남기면 지난 단일 날짜 공연이 그대로 노출된다. 날짜는 KST 기준이다. 시작일·종료일이 둘 다
     * 없는 공연(일정 미정)은 COALESCE가 NULL이라 함께 빠진다 — 노출하면 startDate 내림차순에서 NULL이 맨 앞에 서고,
     * 커서 조건(startDate < 커서)이 NULL을 비교하지 못해 일정 미정 카드가 한 페이지를 넘으면 다음 페이지로 넘어가지
     * 못한다. 일정이 정해지면 다음 수집 때 날짜가 채워져 다시 노출된다.
     */
    private BooleanExpression notEndedCondition() {
        return oversea.endDate.coalesce(oversea.startDate).goe(LocalDate.now());
    }

    /** ILIKE 패턴의 와일드카드(%, _)와 이스케이프 문자(\) 자체를 리터럴로 취급하게 만든다 —
     *  안 하면 키워드에 우연히 %나 _가 들어갔을 때 그 글자가 아니라 와일드카드로 해석된다. */
    private static String escapeLikePattern(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * cursorId==0이거나 cursorStartDate가 없으면(초회 요청) 조건 없이 처음부터 조회한다. 그 외에는
     * 요청이 실어 보낸 (cursorId, cursorStartDate)를 키셋 페이지네이션 조건으로 쓴다 — startDate
     * 내림차순 정렬과 짝을 맞춰 "더 과거" 방향으로 다음 페이지를 진행한다({@code startDate < cursorStartDate
     * OR (startDate = cursorStartDate AND id < cursorId)}). PerformanceController의 imminent
     * 커서(날짜 오름차순, {@code >})와 방향만 반대인 동일한 패턴.
     */
    private BooleanExpression dateCursorCondition(Long cursorId, LocalDate cursorStartDate) {
        if (cursorId == null || cursorId == 0L || cursorStartDate == null) return null;
        return oversea.startDate.lt(cursorStartDate)
                .or(oversea.startDate.eq(cursorStartDate).and(oversea.id.lt(cursorId)));
    }

    public List<CountryCode> findTop3CountriesByCount() {
        return queryFactory.select(oversea.country)
                .from(oversea)
                .where(oversea.country.isNotNull()
                        .and(oversea.country.ne(CountryCode.ETC)))
                .groupBy(oversea.country)
                .orderBy(oversea.country.count().desc())
                .limit(3)
                .fetch();
    }

    public List<AutoCompleteData> findAllForAutoComplete() {
        return queryFactory.selectFrom(oversea)
                .orderBy(oversea.id.asc())
                .fetch()
                .stream()
                // id는 ticketmasterId(외부 ID)가 아니라 묶음 id다 — 즐겨찾기가 이 Long형 id를 받기 때문.
                .map(o -> new AutoCompleteData(String.valueOf(o.getId()), o.getName(), o.getCity(),
                        PerformanceType.OVERSEA, o.getCountryTag()))
                .toList();
    }
}

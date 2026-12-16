package com.yeogong.demo.genre;

import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.JPAExpressions;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.QPerformance;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * KOPIS 수집 대상에서 뺀 장르(비수집 장르)와 카테고리에서 뺀 장르를 가리는 규칙 모음.
 *
 * <p>공연과 장르의 연결({@link GenreAssociation})에는 {@code blocked} 플래그가 있다. 비수집 장르 연결은 저장될 때
 * {@code blocked = true}로 들어가고(수집 단계에서도 데이터는 그대로 저장한다), 조회 쪽은 이 플래그 하나만 본다.</p>
 * <ul>
 *   <li><b>장르 표시</b> — 응답의 장르 목록은 {@code blocked = false}인 연결만 싣는다({@link #visibleGenres}).</li>
 *   <li><b>장르 필터</b> — 장르 조건 서브쿼리는 {@code blocked = false}인 연결만 본다. 요청의 장르가 비수집 장르면
 *       필터 자체를 적용하지 않는다({@link #isNonCollected}).</li>
 *   <li><b>공연 가림</b> — KOPIS 공연은 {@code blocked = false}인 장르 연결이 하나라도 있어야 보인다
 *       ({@link #notHiddenKopis}). 창작자 공연({@code kopis_id IS NULL})은 항상 보인다.</li>
 * </ul>
 *
 * <p>장르 사이에 우열은 없다 — 비수집 장르가 아니면 FREE/DAEHAKRO를 포함해 모두 {@code blocked = false}로 들어간다.
 * 그래서 비수집 장르와 FREE/DAEHAKRO만 가진 KOPIS 공연은 그 FREE/DAEHAKRO 연결 때문에 보인다(장르 표시는 FREE/DAEHAKRO만).</p>
 */
public final class CollectedGenrePolicy {

    /**
     * 수집을 중단한 KOPIS 장르(BatchConfig.kopisFetchJob에서 Step을 뺀 장르와 같아야 한다)와 카테고리에서 뺀 실험창작극.
     * 실험창작극은 KOPIS 대응 장르가 없고 이 장르로 등록된 공연도 없어, 연극제·축제 탭으로 바꾸면서 카테고리·선택지에서 뺐다.
     */
    public static final Set<GenreType> NON_COLLECTED = EnumSet.of(
            GenreType.CLASSICAL, GenreType.KOREAN_TRADITIONAL, GenreType.POPULAR_MUSIC,
            GenreType.DANCE, GenreType.CIRCUS_MAGIC, GenreType.COMPLEX, GenreType.EXPERIMENTAL);

    private CollectedGenrePolicy() {
    }

    public static boolean isNonCollected(GenreType genre) {
        return genre != null && NON_COLLECTED.contains(genre);
    }

    /**
     * 공연 등록/수정으로 새로 붙이려는 장르에 비수집 장르가 있으면 거부한다(IllegalArgumentException → 400).
     * 이미 붙어 있는 장르를 떼는 것은 막지 않는다.
     */
    public static void assertSelectable(Collection<GenreType> genres) {
        if (genres == null) {
            return;
        }
        List<GenreType> rejected = genres.stream().filter(CollectedGenrePolicy::isNonCollected).distinct().toList();
        if (!rejected.isEmpty()) {
            throw new IllegalArgumentException("더 이상 선택할 수 없는 장르입니다: " + rejected);
        }
    }

    /**
     * FREE는 창작자가 직접 고르는 장르가 아니라 가격에서 서버가 정한다({@link #syncFreeGenre}). 등록/수정 요청에
     * FREE가 들어 있으면 거부한다(IllegalArgumentException → 400). 이미 붙어 있는 FREE를 떼는 요청은 막지 않는다.
     */
    public static void assertFreeNotSelected(Collection<GenreType> genres) {
        if (genres != null && genres.contains(GenreType.FREE)) {
            throw new IllegalArgumentException(
                    "무료 장르(FREE)는 직접 선택할 수 없습니다. 모든 티켓 중 최저가가 0원이면 자동으로 붙습니다");
        }
    }

    /**
     * 창작자 공연의 FREE 장르를 가격(티켓 최저가)에 맞춘다: 최저가가 0원이면 붙이고, 아니면 뗀다. 무료 공연 필터
     * (목록 {@code price=0})가 쓰는 기준({@code performance.price}, 티켓 최솟값)과 같아서 두 경로가 어긋나지 않는다.
     * 가격을 알 수 없으면({@code minPrice == null}) FREE는 붙이지 않는다.
     */
    public static List<GenreEntity> syncFreeGenre(List<GenreEntity> genres, Long minPrice,
                                                  Supplier<GenreEntity> freeGenre) {
        List<GenreEntity> result = new ArrayList<>(genres.stream()
                .filter(g -> g.getGenreType() != GenreType.FREE)
                .toList());
        if (minPrice != null && minPrice == 0L) {
            result.add(freeGenre.get());
        }
        return result;
    }

    /** 비수집 장르를 뺀 목록. 회원 선호 장르처럼 공연과 무관한 장르 목록에 쓴다. */
    public static List<GenreType> collectedOnly(List<GenreType> genres) {
        return genres.stream().filter(g -> !NON_COLLECTED.contains(g)).toList();
    }

    /** 응답에 실을 공연의 장르 목록 — 차단({@code blocked})되지 않은 연결만. */
    public static List<GenreType> visibleGenres(Performance performance) {
        return performance.getGenreAssociations().stream()
                .filter(ga -> !ga.isBlocked())
                .map(ga -> ga.getGenre().getGenreType())
                .toList();
    }

    /**
     * "보여줄 공연" 조건: 창작자 공연이거나, 차단되지 않은 장르 연결이 하나라도 있다.
     * 비수집 장르만 붙은 KOPIS 공연, 장르 연결이 없는 KOPIS 공연이 빠진다.
     */
    public static BooleanExpression notHiddenKopis(QPerformance performance) {
        QGenreAssociation visibleAssoc = new QGenreAssociation("visibleGenreAssoc");

        BooleanExpression hasVisibleGenre = JPAExpressions.selectOne()
                .from(visibleAssoc)
                .where(visibleAssoc.performance.eq(performance).and(visibleAssoc.blocked.isFalse()))
                .exists();

        return performance.kopisId.isNull().or(hasVisibleGenre);
    }
}

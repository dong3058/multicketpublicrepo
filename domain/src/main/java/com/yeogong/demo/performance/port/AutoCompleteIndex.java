package com.yeogong.demo.performance.port;

import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;

import java.util.Collection;
import java.util.List;

/**
 * 공연 자동완성 색인(Redis) 갱신과 검색.
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code AutoCompleteRedisService}이다.</p>
 */
public interface AutoCompleteIndex {

    void upsert(String id, String title, String venue, PerformanceType performanceType);

    void remove(String id, PerformanceType performanceType);

    void removeAll(Collection<String> ids, PerformanceType performanceType);

    void uploadAutoCompleteData();

    /**
     * 정규화된 검색어로 공연명·장소명 부분일치 검색을 한다(최대 5건).
     *
     * @param normalizedWord  {@link AutoCompleteData#normalizeForSearch}로 정규화한 검색어
     * @param performanceType 국내/해외 구분 — null이면 둘 다 찾는다
     * @return 검색 결과. 검색 엔진이 쿼리 문법 오류를 내면 결과 없음(빈 목록)으로 돌려준다
     */
    List<AutoCompleteData> search(String normalizedWord, PerformanceType performanceType);
}

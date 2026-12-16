package com.yeogong.demo.performance.repository;

import com.yeogong.demo.favorite.PerformanceType;

import java.util.List;

public interface AutoCompleteRedisCustomRepo {

    List<AutoCompleteDocument> findByTitleTextSearch(String title);

    List<AutoCompleteDocument> findByVenueTextSearch(String venue);

    List<AutoCompleteDocument> findByTitleTextSearchOrVenueTextSearch(String title, String venue);

    /** 국내/해외 분기가 지정된 자동완성 검색 — performanceType으로 탐색 대상을 좁힌다. */
    List<AutoCompleteDocument> findByTitleTextSearchOrVenueTextSearchAndPerformanceType(
            String title, String venue, PerformanceType performanceType);
}

package com.yeogong.demo.performance.repository;

import com.redis.om.spring.search.stream.EntityStream;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 검색은 정규화된 titleNoSpace/venueNoSpace(WITHSUFFIXTRIE)로만 한다 — 인자는 이미
 * {@link AutoCompleteData#normalizeForSearch}로 정규화된 값이어야 한다. 응답의 title/venue는 문서에
 * 같이 저장된 원문이 그대로 실려 온다.
 */
@Component
@RequiredArgsConstructor
public class AutoCompleteRedisRepoImpl implements AutoCompleteRedisCustomRepo {

    private static final int LIMIT = 5;

    private final EntityStream entityStream;

    @Override
    public List<AutoCompleteDocument> findByTitleTextSearch(String title) {
        return entityStream.of(AutoCompleteDocument.class)
                .filter(AutoCompleteDocument$.TITLE_NO_SPACE.containing(title))
                .limit(LIMIT)
                .collect(Collectors.toList());
    }

    @Override
    public List<AutoCompleteDocument> findByVenueTextSearch(String venue) {
        return entityStream.of(AutoCompleteDocument.class)
                .filter(AutoCompleteDocument$.VENUE_NO_SPACE.containing(venue))
                .limit(LIMIT)
                .collect(Collectors.toList());
    }

    @Override
    public List<AutoCompleteDocument> findByTitleTextSearchOrVenueTextSearch(String title, String venue) {
        return entityStream.of(AutoCompleteDocument.class)
                .filter(AutoCompleteDocument$.TITLE_NO_SPACE.containing(title)
                        .or(AutoCompleteDocument$.VENUE_NO_SPACE.containing(venue)))
                .limit(LIMIT)
                .collect(Collectors.toList());
    }

    @Override
    public List<AutoCompleteDocument> findByTitleTextSearchOrVenueTextSearchAndPerformanceType(
            String title, String venue, PerformanceType performanceType) {
        return entityStream.of(AutoCompleteDocument.class)
                .filter(AutoCompleteDocument$.TITLE_NO_SPACE.containing(title)
                        .or(AutoCompleteDocument$.VENUE_NO_SPACE.containing(venue)))
                .filter(AutoCompleteDocument$.PERFORMANCE_TYPE.eq(performanceType))
                .limit(LIMIT)
                .collect(Collectors.toList());
    }
}

package com.yeogong.demo.favorite.port;

import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.dto.FavoriteCursorResponse;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import java.util.Optional;

/** favorite 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.favorite.adapter.FavoritePersistenceAdapter}가 맡는다. */
public interface FavoritePort {

    Optional<Favorite> findByMember_IdAndRefIdAndPerformanceType(Long memberId, Long refId, PerformanceType performanceType);

    Favorite save(Favorite entity);

    void deleteAllByMemberId(Long memberId);

    FavoriteCursorResponse getFavoritesForOversea(Long memberId, CountryTag countryTag, Long cursorId);

    FavoriteCursorResponse getFavoritesForPerformance(Long memberId, GenreType genre, Region region, Long cursorId);

    boolean isFavorited(Long memberId, PerformanceType type, Long refId);

    void softDeleteAllByPerformanceId(Long performanceId);
}

package com.yeogong.demo.favorite.adapter;

import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.dto.FavoriteCursorResponse;
import com.yeogong.demo.favorite.port.FavoritePort;
import com.yeogong.demo.favorite.repository.FavoriteRepository;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link FavoritePort}의 JPA/QueryDSL 구현 — {@link FavoriteRepository}, {@link FavoriteRepositoryAdvance}를 감싼다. */
@Component
@RequiredArgsConstructor
public class FavoritePersistenceAdapter implements FavoritePort {

    private final FavoriteRepository favoriteRepository;
    private final FavoriteRepositoryAdvance favoriteRepositoryAdvance;

    @Override
    public Optional<Favorite> findByMember_IdAndRefIdAndPerformanceType(Long memberId, Long refId, PerformanceType performanceType) {
        return favoriteRepository.findByMember_IdAndRefIdAndPerformanceType(memberId, refId, performanceType);
    }

    @Override
    public Favorite save(Favorite entity) {
        return favoriteRepository.save(entity);
    }

    @Override
    public void deleteAllByMemberId(Long memberId) {
        favoriteRepositoryAdvance.deleteAllByMemberId(memberId);
    }

    @Override
    public FavoriteCursorResponse getFavoritesForOversea(Long memberId, CountryTag countryTag, Long cursorId) {
        return favoriteRepositoryAdvance.getFavoritesForOversea(memberId, countryTag, cursorId);
    }

    @Override
    public FavoriteCursorResponse getFavoritesForPerformance(Long memberId, GenreType genre, Region region, Long cursorId) {
        return favoriteRepositoryAdvance.getFavoritesForPerformance(memberId, genre, region, cursorId);
    }

    @Override
    public boolean isFavorited(Long memberId, PerformanceType type, Long refId) {
        return favoriteRepositoryAdvance.isFavorited(memberId, type, refId);
    }

    @Override
    public void softDeleteAllByPerformanceId(Long performanceId) {
        favoriteRepositoryAdvance.softDeleteAllByPerformanceId(performanceId);
    }
}

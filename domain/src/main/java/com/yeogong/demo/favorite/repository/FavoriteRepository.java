package com.yeogong.demo.favorite.repository;

import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface FavoriteRepository extends JpaRepository<Favorite, Long> {
    Optional<Favorite> findByMember_IdAndRefIdAndPerformanceType(Long memberId, Long refId, PerformanceType performanceType);

    List<Favorite> findAllByRefIdAndPerformanceType(Long refId, PerformanceType performanceType);
}

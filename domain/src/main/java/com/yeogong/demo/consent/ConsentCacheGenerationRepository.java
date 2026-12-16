package com.yeogong.demo.consent;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ConsentCacheGenerationRepository extends JpaRepository<ConsentCacheGeneration, Long> {

    // append-only라 가장 큰 id(=가장 최근 추가된 행)가 곧 "현재 세대"다. RedisUserInfoService가
    // Redis에도 세대 포인터가 없을 때(콜드스타트, 플러시 등) 폴백으로 조회한다.
    Optional<ConsentCacheGeneration> findTopByOrderByIdDesc();
}

package com.yeogong.demo.performance.overseas.port;

import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaResponseDto;
import java.util.List;
import java.util.Optional;

/** overseas 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.performance.overseas.adapter.OverseaPerformancePersistenceAdapter}가 맡는다. */
public interface OverseaPerformancePort {

    List<CountryCode> findTop3CountriesByCount();

    OverseaResponseDto getPerformances(OverseaPageRequest req, Long memberId);

    Optional<OverseaPerformanceGroup> findById(Long id);
}

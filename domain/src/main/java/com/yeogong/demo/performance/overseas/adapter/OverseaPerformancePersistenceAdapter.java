package com.yeogong.demo.performance.overseas.adapter;

import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaResponseDto;
import com.yeogong.demo.performance.overseas.port.OverseaPerformancePort;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link OverseaPerformancePort}의 JPA/QueryDSL 구현 — {@link OverseaAdvanceRepository}, {@link OverseaPerformanceGroupRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class OverseaPerformancePersistenceAdapter implements OverseaPerformancePort {

    private final OverseaAdvanceRepository overseaAdvanceRepository;
    private final OverseaPerformanceGroupRepository overseaPerformanceGroupRepository;

    @Override
    public List<CountryCode> findTop3CountriesByCount() {
        return overseaAdvanceRepository.findTop3CountriesByCount();
    }

    @Override
    public OverseaResponseDto getPerformances(OverseaPageRequest req, Long memberId) {
        return overseaAdvanceRepository.getPerformances(req, memberId);
    }

    @Override
    public Optional<OverseaPerformanceGroup> findById(Long id) {
        return overseaPerformanceGroupRepository.findById(id);
    }
}

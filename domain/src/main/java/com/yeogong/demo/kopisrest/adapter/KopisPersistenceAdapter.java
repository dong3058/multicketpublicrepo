package com.yeogong.demo.kopisrest.adapter;

import com.yeogong.demo.kopisrest.dto.OrderAggregateRow;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.kopisrest.port.KopisPort;
import com.yeogong.demo.kopisrest.repository.KopisOrderQueryRepository;
import com.yeogong.demo.kopisrest.repository.KopisOutboundItemRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link KopisPort}의 JPA/QueryDSL 구현 — {@link KopisOrderQueryRepository}, {@link KopisOutboundItemRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class KopisPersistenceAdapter implements KopisPort {

    private final KopisOrderQueryRepository kopisOrderQueryRepository;
    private final KopisOutboundItemRepository kopisOutboundItemRepository;

    @Override
    public List<OrderAggregateRow> getAggregates(Long minPerformanceId, Long maxPerformanceId, LocalDateTime from, LocalDateTime to) {
        return kopisOrderQueryRepository.getAggregates(minPerformanceId, maxPerformanceId, from, to);
    }

    @Override
    public boolean existsStagedSummary(KopisOutboundGubun gubun, LocalDate targetDate, Long minPerformanceId, Long maxPerformanceId) {
        return kopisOutboundItemRepository.existsStagedSummary(gubun, targetDate, minPerformanceId, maxPerformanceId);
    }

    @Override
    public KopisOutboundItem save(KopisOutboundItem entity) {
        return kopisOutboundItemRepository.save(entity);
    }
}

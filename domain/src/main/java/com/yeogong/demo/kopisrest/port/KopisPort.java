package com.yeogong.demo.kopisrest.port;

import com.yeogong.demo.kopisrest.dto.OrderAggregateRow;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** kopisrest 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.kopisrest.adapter.KopisPersistenceAdapter}가 맡는다. */
public interface KopisPort {

    List<OrderAggregateRow> getAggregates(Long minPerformanceId, Long maxPerformanceId, LocalDateTime from, LocalDateTime to);

    boolean existsStagedSummary(KopisOutboundGubun gubun, LocalDate targetDate, Long minPerformanceId, Long maxPerformanceId);

    KopisOutboundItem save(KopisOutboundItem entity);
}

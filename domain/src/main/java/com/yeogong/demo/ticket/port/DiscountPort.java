package com.yeogong.demo.ticket.port;

import com.yeogong.demo.ticket.entity.Discount;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** ticket 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.ticket.adapter.DiscountPersistenceAdapter}가 맡는다. */
public interface DiscountPort {

    void deleteAllByPerformanceId(Long performanceId);

    Optional<Discount> findById(Long id);

    List<Discount> findAllById(Collection<Long> ids);

    List<Discount> findByPerformanceIdAndDeletedFalse(Long performanceId);

    List<Discount> findBySeasonIdAndDeletedFalse(Long seasonId);

    Discount save(Discount entity);

    List<Discount> saveAll(Iterable<Discount> entities);

    void delete(Discount entity);

    void softDeleteAllByPerformanceId(Long performanceId);
}

package com.yeogong.demo.ticket.adapter;

import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.ticket.repository.DiscountRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link DiscountPort}의 JPA/QueryDSL 구현 — {@link DiscountRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class DiscountPersistenceAdapter implements DiscountPort {

    private final DiscountRepository discountRepository;

    @Override
    public void deleteAllByPerformanceId(Long performanceId) {
        discountRepository.deleteAllByPerformanceId(performanceId);
    }

    @Override
    public Optional<Discount> findById(Long id) {
        return discountRepository.findById(id);
    }

    @Override
    public List<Discount> findAllById(Collection<Long> ids) {
        return discountRepository.findAllById(ids);
    }

    @Override
    public List<Discount> findByPerformanceIdAndDeletedFalse(Long performanceId) {
        return discountRepository.findBySeason_PerformanceIdAndDeletedFalse(performanceId);
    }

    @Override
    public List<Discount> findBySeasonIdAndDeletedFalse(Long seasonId) {
        return discountRepository.findBySeasonIdAndDeletedFalse(seasonId);
    }

    @Override
    public Discount save(Discount entity) {
        return discountRepository.save(entity);
    }

    @Override
    public List<Discount> saveAll(Iterable<Discount> entities) {
        return discountRepository.saveAll(entities);
    }

    @Override
    public void delete(Discount entity) {
        discountRepository.delete(entity);
    }

    @Override
    public void softDeleteAllByPerformanceId(Long performanceId) {
        discountRepository.softDeleteAllByPerformanceId(performanceId);
    }
}

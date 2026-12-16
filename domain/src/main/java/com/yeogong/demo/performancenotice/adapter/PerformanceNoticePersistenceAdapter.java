package com.yeogong.demo.performancenotice.adapter;

import com.yeogong.demo.performancenotice.PerformanceNotice;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeCursorResponse;
import com.yeogong.demo.performancenotice.port.PerformanceNoticePort;
import com.yeogong.demo.performancenotice.repository.PerformanceNoticeAdvanceRepository;
import com.yeogong.demo.performancenotice.repository.PerformanceNoticeRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link PerformanceNoticePort}의 JPA/QueryDSL 구현 — {@link PerformanceNoticeRepository}, {@link PerformanceNoticeAdvanceRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class PerformanceNoticePersistenceAdapter implements PerformanceNoticePort {

    private final PerformanceNoticeRepository performanceNoticeRepository;
    private final PerformanceNoticeAdvanceRepository performanceNoticeAdvanceRepository;

    @Override
    public void delete(PerformanceNotice entity) {
        performanceNoticeRepository.delete(entity);
    }

    @Override
    public Optional<PerformanceNotice> findById(Long id) {
        return performanceNoticeRepository.findById(id);
    }

    @Override
    public Optional<Long> findOwnerIdByNoticeId(Long id) {
        return performanceNoticeRepository.findOwnerIdByNoticeId(id);
    }

    @Override
    public void flush() {
        performanceNoticeRepository.flush();
    }

    @Override
    public PerformanceNotice save(PerformanceNotice entity) {
        return performanceNoticeRepository.save(entity);
    }

    @Override
    public PerformanceNoticeCursorResponse getList(Long performanceId, Long cursorId) {
        return performanceNoticeAdvanceRepository.getList(performanceId, cursorId);
    }

    @Override
    public boolean hasSuccessOrder(Long memberId, Long performanceId) {
        return performanceNoticeAdvanceRepository.hasSuccessOrder(memberId, performanceId);
    }
}

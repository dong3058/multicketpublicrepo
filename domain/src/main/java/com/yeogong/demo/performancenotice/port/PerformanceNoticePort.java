package com.yeogong.demo.performancenotice.port;

import com.yeogong.demo.performancenotice.PerformanceNotice;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeCursorResponse;
import java.util.Optional;

/** performancenotice 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.performancenotice.adapter.PerformanceNoticePersistenceAdapter}가 맡는다. */
public interface PerformanceNoticePort {

    void delete(PerformanceNotice entity);

    Optional<PerformanceNotice> findById(Long id);

    Optional<Long> findOwnerIdByNoticeId(Long id);

    void flush();

    PerformanceNotice save(PerformanceNotice entity);

    PerformanceNoticeCursorResponse getList(Long performanceId, Long cursorId);

    boolean hasSuccessOrder(Long memberId, Long performanceId);
}

package com.yeogong.demo.creator.draft.adapter;

import com.yeogong.demo.creator.draft.PerformanceDraft;
import com.yeogong.demo.creator.draft.PerformanceDraftRepository;
import com.yeogong.demo.creator.draft.port.PerformanceDraftPort;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link PerformanceDraftPort}의 JPA/QueryDSL 구현 — {@link PerformanceDraftRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class PerformanceDraftPersistenceAdapter implements PerformanceDraftPort {

    private final PerformanceDraftRepository performanceDraftRepository;

    @Override
    public void deleteByMemberId(Long memberId) {
        performanceDraftRepository.deleteByMemberId(memberId);
    }

    @Override
    public Optional<PerformanceDraft> findByMemberId(Long memberId) {
        return performanceDraftRepository.findByMemberId(memberId);
    }

    @Override
    public PerformanceDraft save(PerformanceDraft entity) {
        return performanceDraftRepository.save(entity);
    }
}

package com.yeogong.demo.creator.draft.port;

import com.yeogong.demo.creator.draft.PerformanceDraft;
import java.util.Optional;

/** draft 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.creator.draft.adapter.PerformanceDraftPersistenceAdapter}가 맡는다. */
public interface PerformanceDraftPort {

    void deleteByMemberId(Long memberId);

    Optional<PerformanceDraft> findByMemberId(Long memberId);

    PerformanceDraft save(PerformanceDraft entity);
}

package com.yeogong.demo.creator.draft;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PerformanceDraftRepository extends JpaRepository<PerformanceDraft, Long> {

    Optional<PerformanceDraft> findByMemberId(Long memberId);

    void deleteByMemberId(Long memberId);
}

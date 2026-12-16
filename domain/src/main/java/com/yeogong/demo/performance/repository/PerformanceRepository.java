package com.yeogong.demo.performance.repository;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.PerformanceCreatorId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PerformanceRepository extends JpaRepository<Performance, Long> {

    /** 공개 상세 조회 직전 확인용 — 삭제된 공연(창작자 직접 삭제, 창작자 탈퇴)은 조회되지 않는다. */
    boolean existsByIdAndDeletedFalse(Long id);

    // genreAssociations는 LAZY라 open-in-view: false 환경에서 트랜잭션 밖(예: PerformanceService)에서
    // 컬렉션에 접근하면 LazyInitializationException이 난다 — MemberRepository.findById와 동일한
    // 이유로 fetch join으로 오버라이드한다. crewInfos는 이미 FetchType.EAGER라 별도 처리가 필요 없다.
    @Override
    @Query("SELECT p FROM Performance p LEFT JOIN FETCH p.genreAssociations ga LEFT JOIN FETCH ga.genre WHERE p.id = :id")
    Optional<Performance> findById(@Param("id") Long id);

    List<Performance> findAllByKopisIdIn(List<String> kopisIds);

    @Query("SELECT p.member.id FROM Performance p WHERE p.id = :id")
    Optional<Long> findMemberIdByPerformanceId(@Param("id") Long id);


    /** 회원 탈퇴 후처리용 — 이미 삭제된 공연까지 포함한 그 회원의 공연 id 전체. */
    @Query("SELECT p.id FROM Performance p WHERE p.member.id = :memberId")
    List<Long> findIdsByMemberId(@Param("memberId") Long memberId);

    long countByMemberIdAndDeletedFalse(Long memberId);

    /** 정산 자동 배치용 — 정산 후보에 등장하는 여러 공연의 창작자 id를 한 번의 쿼리로 묶어 조회한다. */
    @Query("SELECT new com.yeogong.demo.performance.dto.PerformanceCreatorId(p.id, p.member.id) " +
            "FROM Performance p WHERE p.id IN :ids")
    List<PerformanceCreatorId> findCreatorIdsByIdIn(@Param("ids") List<Long> ids);
}

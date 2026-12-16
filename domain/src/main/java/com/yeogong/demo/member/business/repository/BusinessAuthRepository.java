package com.yeogong.demo.member.business.repository;

import com.yeogong.demo.member.domain.entity.BusinessAuth;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BusinessAuthRepository extends JpaRepository<BusinessAuth, Long> {

    /** 회원당 1건(1:1)을 강제하기 위한 중복 제출 방지 — Member와 JPA 연관관계 없이 memberId로만 조회한다. */
    boolean existsByMemberId(Long memberId);

    /** 회원 탈퇴 시 연쇄 soft-delete 대상 조회 (Member.businessAuths 연관관계가 없으므로 조회로 대체). */
    List<BusinessAuth> findAllByMemberId(Long memberId);

    /** 회원 탈퇴 후처리 마지막 단계(member row 삭제 직전)에서 계좌 인증 행을 지운다. */
    @Modifying
    @Query("DELETE FROM BusinessAuth b WHERE b.memberId = :memberId")
    int deleteAllByMemberId(@Param("memberId") Long memberId);

    /** creator 본인 정보 조회(MemberService.readMeService)에서 현재 유효한 사업자 인증 1건을 가져온다. */
    Optional<BusinessAuth> findByMemberIdAndDeletedFalse(Long memberId);
}

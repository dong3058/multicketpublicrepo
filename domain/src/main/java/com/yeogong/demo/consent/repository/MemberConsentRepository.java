package com.yeogong.demo.consent.repository;

import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.MemberConsent;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MemberConsentRepository extends JpaRepository<MemberConsent, Long> {

    // document를 fetch join으로 함께 가져온다 — ConsentHistoryItem.from()이 매 row마다
    // consent.getDocument()를 읽으므로, join 없이는 조회 건수만큼 N+1 쿼리가 나간다.
    @Query("SELECT mc FROM MemberConsent mc JOIN FETCH mc.document WHERE mc.member.id = :memberId")
    List<MemberConsent> findByMember_Id(@Param("memberId") Long memberId);

    Optional<MemberConsent> findByMember_IdAndType(Long memberId, ConsentType type);

    /**
     * 관리자가 같은 타입의 새 약관 문서를 등록했을 때, 그 타입에 대해
     * 현재 agreed=true인 회원 전원의 상태를 일괄 초기화한다. 회원별로 엔티티를 로딩해 하나씩
     * {@code MemberConsent.applyConsent()}를 호출하는 대신 벌크 UPDATE 하나로 처리한다 — 대상이
     * 전체 회원 중 "그 타입에 동의한" 부분집합이라 잠재적으로 크고, 이 시점에 개별 엔티티 로딩은
     * 불필요한 비용이기 때문이다. {@code agreed_at}은 SET 절에서 제외한다 — 회원이 지금 다시
     * 동의한 게 아니므로 "마지막으로 실제 동의한 시각"을 덮어쓰면 안 된다(MemberConsent.applyConsent
     * 참고). {@code flushAutomatically = true}로, 같은 트랜잭션에서 이 쿼리 이전에 변경된 엔티티
     * (예: ConsentDocumentService.register()가 방금 markDeleted()한 이전 문서)를 먼저 DB에
     * 반영한 뒤 이 벌크 쿼리를 실행한다 — 그렇지 않으면 뒤이은 {@code clearAutomatically}가 아직
     * flush되지 않은 변경을 그냥 버려버린다. {@code clearAutomatically = true}는 영속성 컨텍스트를
     * 비워, 이후 같은 트랜잭션에서 이 테이블을 다시 조회할 때 stale 상태를 읽지 않게 한다.
     */
    /** 회원 탈퇴 시 약관 동의 이력을 행째 지운다. */
    @Modifying
    @Query("DELETE FROM MemberConsent mc WHERE mc.member.id = :memberId")
    int deleteAllByMemberId(@Param("memberId") Long memberId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE MemberConsent mc SET mc.document = :newDocument, mc.agreed = false " +
            "WHERE mc.type = :type AND mc.agreed = true")
    int resetAgreedByType(@Param("type") ConsentType type, @Param("newDocument") ConsentDocument newDocument);
}

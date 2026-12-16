package com.yeogong.demo.member.repository;

import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.entity.Member;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface MemberRepository extends JpaRepository<Member, Long> {

    // genreAssociations는 LAZY라 open-in-view: false 환경에서 트랜잭션 밖에서 컬렉션에 접근하면
    // LazyInitializationException이 난다 — fetch join으로 오버라이드해 항상 함께 로딩한다
    // (PerformanceRepository.findById가 이와 동일한 이유를 참조한다).
    @Override
    @Query("SELECT m FROM Member m LEFT JOIN FETCH m.genreAssociations ga LEFT JOIN FETCH ga.genre WHERE m.id = :id")
    Optional<Member> findById(@Param("id") Long id);

    // findById와 동일한 이유로 fetch join.
    @Query("SELECT m FROM Member m LEFT JOIN FETCH m.genreAssociations ga LEFT JOIN FETCH ga.genre WHERE m.email = :email")
    Optional<Member> findByEmail(@Param("email") String email);

    @Query("SELECT m FROM Member m LEFT JOIN FETCH m.genreAssociations ga LEFT JOIN FETCH ga.genre " +
            "WHERE m.loginType = :loginType AND m.providerId = :providerId")
    Optional<Member> findByLoginTypeAndProviderId(@Param("loginType") LoginType loginType,
                                                   @Param("providerId") String providerId);

    Boolean existsByEmail(String email);
    Boolean existsByCiHash(String ciHash);
    Boolean existsByCiHashAndIdNot(String ciHash, Long id);
    Optional<Member> findByCiHash(String ciHash);

    // 본인인증 결과 반영(IdentityVerificationService.applyVerifiedIdentity) — 엔티티를 다시 조회하지 않고
    // 벌크 UPDATE로 쓴다. phoneNumber 파라미터는 SET 대상 속성에서 타입이 추론되어 PhoneNumberConverter
    // (암호화)가 그대로 적용된다. 벌크 UPDATE는 auditing 리스너를 거치지 않으므로 updateDate를 직접 갱신한다.
    @Modifying
    @Query("UPDATE Member m SET m.phoneNumber = :phoneNumber, m.name = :name, " +
            "m.year = :year, m.month = :month, m.day = :day, m.gender = :gender, m.ciHash = :ciHash, " +
            "m.authCheck = :authCheck, m.authCheckAt = :authCheckAt, m.updateDate = :updateDate " +
            "WHERE m.id = :id")
    int updateVerificationInfo(@Param("id") Long id,
                               @Param("phoneNumber") String phoneNumber,
                               @Param("name") String name,
                               @Param("year") Integer year,
                               @Param("month") Integer month,
                               @Param("day") Integer day,
                               @Param("gender") Gender gender,
                               @Param("ciHash") String ciHash,
                               @Param("authCheck") Boolean authCheck,
                               @Param("authCheckAt") LocalDateTime authCheckAt,
                               @Param("updateDate") LocalDateTime updateDate);

    @Modifying
    @Query("UPDATE Member m SET m.businessAuthCompleted = false, m.updateDate = :updateDate WHERE m.id = :id")
    int resetBusinessAuthCompleted(@Param("id") Long id, @Param("updateDate") LocalDateTime updateDate);

    // FcmService.sendTicketNotificationsFromMq가 발송 전 주문 관련 알림 수신 동의 여부를 걸러내는 데
    // 쓴다 — id 목록만 필요하므로 엔티티 전체 대신 id 프로퍼티만 조회한다. 파생쿼리 메서드명으로는
    // "find"와 "By" 사이 단어(Id)가 프로퍼티 선택이 아니라 장식용으로 무시되어 엔티티 전체가 조회되므로
    // (반환타입 List<Long>과 불일치 — "Result type is 'Long' but the query returned a 'Member'" 에러),
    // @Query로 명시적으로 id만 select한다.
    @Query("SELECT m.id FROM Member m WHERE m.id IN :ids AND m.orderNotificationEnabled = true")
    List<Long> findIdByIdInAndOrderNotificationEnabledTrue(@Param("ids") List<Long> ids);
}

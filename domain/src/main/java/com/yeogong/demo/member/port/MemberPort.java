package com.yeogong.demo.member.port;

import com.yeogong.demo.member.domain.FreezeReason;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.entity.Member;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** member 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.member.adapter.MemberPersistenceAdapter}가 맡는다. */
public interface MemberPort {

    void delete(Member entity);

    Optional<Member> findByEmail(String email);

    Optional<Member> findById(Long id);

    void checkDuplicateCi(String ciHash, Long memberId);

    Boolean checkExist(String email);

    Optional<Member> findByCiHash(String ciHash);

    Optional<Member> findByLoginTypeAndProviderId(LoginType loginType, String providerId);

    Set<Long> findOrderNotificationEnabledMemberIds(List<Long> ids);

    void freezeMemberByEmail(String email, FreezeReason reason);

    void resetBusinessAuthCompleted(Long memberId);

    Member saveMember(Member m);

    void updateVerificationInfo(Member member);

    void updateLastLoginAt(Long id);

    void updateProviderRefreshToken(Long id, String refreshToken);
}

package com.yeogong.demo.member.adapter;

import com.yeogong.demo.member.domain.FreezeReason;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.member.repository.MemberRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link MemberPort}의 JPA/QueryDSL 구현 — {@link MemberRepository}, {@link MemberAdvanceRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class MemberPersistenceAdapter implements MemberPort {

    private final MemberRepository memberRepository;
    private final MemberAdvanceRepository memberAdvanceRepository;

    @Override
    public void delete(Member entity) {
        memberRepository.delete(entity);
    }

    @Override
    public Optional<Member> findByEmail(String email) {
        return memberRepository.findByEmail(email);
    }

    @Override
    public Optional<Member> findById(Long id) {
        return memberRepository.findById(id);
    }

    @Override
    public void checkDuplicateCi(String ciHash, Long memberId) {
        memberAdvanceRepository.checkDuplicateCi(ciHash, memberId);
    }

    @Override
    public Boolean checkExist(String email) {
        return memberAdvanceRepository.checkExist(email);
    }

    @Override
    public Optional<Member> findByCiHash(String ciHash) {
        return memberAdvanceRepository.findByCiHash(ciHash);
    }

    @Override
    public Optional<Member> findByLoginTypeAndProviderId(LoginType loginType, String providerId) {
        return memberAdvanceRepository.findByLoginTypeAndProviderId(loginType, providerId);
    }

    @Override
    public Set<Long> findOrderNotificationEnabledMemberIds(List<Long> ids) {
        return memberAdvanceRepository.findOrderNotificationEnabledMemberIds(ids);
    }

    @Override
    public void freezeMemberByEmail(String email, FreezeReason reason) {
        memberAdvanceRepository.freezeMemberByEmail(email, reason);
    }

    @Override
    public void resetBusinessAuthCompleted(Long memberId) {
        memberAdvanceRepository.resetBusinessAuthCompleted(memberId);
    }

    @Override
    public Member saveMember(Member m) {
        return memberAdvanceRepository.saveMember(m);
    }

    @Override
    public void updateVerificationInfo(Member member) {
        memberAdvanceRepository.updateVerificationInfo(member);
    }

    @Override
    public void updateLastLoginAt(Long id) {
        memberAdvanceRepository.updateLastLoginAt(id);
    }

    @Override
    public void updateProviderRefreshToken(Long id, String refreshToken) {
        memberAdvanceRepository.updateProviderRefreshToken(id, refreshToken);
    }
}

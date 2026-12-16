package com.yeogong.demo.member.repository;

import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.exception.ResourceConflictException;

import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.FreezeReason;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.service.MemberStatusTransitionService;
import com.yeogong.demo.member.port.MemberAuthStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@RequiredArgsConstructor
@Repository
public class MemberAdvanceRepository {

    private final MemberRepository memberRepository;
    private final MemberStatusTransitionService memberStatusTransitionService;
    private final MemberCacheRefresher memberCacheRefresher;
    private final MemberAuthStore redisUserInfoService;

    public Member saveMember(Member m) {
        return memberRepository.save(m);
    }

    public Boolean checkExist(String email) {
        if (memberRepository.existsByEmail(email)) {
            throw new ResourceConflictException("이미 존재하는 회원");
        }
        return true;
    }

    public Optional<Member> findById(Long id) {
        return memberRepository.findById(id);
    }

    public Optional<Member> findByEmail(String email) {
        return memberRepository.findByEmail(email);
    }

    /** OAuth2 로그인 1차 회원 조회 — 같은 provider의 동일 계정인지를 이메일보다 먼저, 더 정확하게 식별한다. */
    public Optional<Member> findByLoginTypeAndProviderId(LoginType loginType, String providerId) {
        return memberRepository.findByLoginTypeAndProviderId(loginType, providerId);
    }

    @Transactional
    public void updateLastLoginAt(Long id) {
        memberRepository.findById(id).ifPresent(Member::updateLastLoginAt);
    }

    /** {@link Member#updateProviderRefreshToken(String)}로 위임 — null/blank는 도메인 메서드가 무시한다. */
    @Transactional
    public void updateProviderRefreshToken(Long id, String refreshToken) {
        memberRepository.findById(id).ifPresent(m -> m.updateProviderRefreshToken(refreshToken));
    }

    /**
     * 로그인 5회 연속 실패({@code LoginFilter}) 또는 비밀번호 재설정 인증 5회 실패
     * ({@code MailService.checkAuthCodeForPasswordReset}) 시 호출한다. 로그인 경로는 COMPLETE가 아닌 회원에
     * 도달할 가능성이 없다 — {@code CustomUserDetailService.loadUserByUsername}이 PENDING/FROZEN
     * 회원을 비밀번호 검증 전에 이미 걸러낸다. 반면 비밀번호 재설정 경로는 PENDING/이미 FROZEN 회원도 올 수 있어,
     * COMPLETE일 때만 동결한다(그 외 상태에서 FREEZE 전이는 정의돼 있지 않아 예외가 난다). {@code reason}은
     * 관리자·CS 확인용으로 {@link Member#recordFreeze}가 시각과 함께 남긴다.
     */
    @Transactional
    public void freezeMemberByEmail(String email, FreezeReason reason) {
        memberRepository.findByEmail(email)
                .filter(m -> m.getMemberStatus() == MemberStatus.COMPLETE)
                .ifPresent(m -> {
                    memberStatusTransitionService.transition(m, MemberEvent.FREEZE);
                    m.recordFreeze(reason);
                    // 동결된 계정은 이미 로그인된 모든 기기의 세션도 함께 끊는다 — 동결 후에도 refresh 토큰이 살아 있으면
                    // 해제되는 순간 예전 세션이 그대로 되살아난다. 회원 정보 캐시도 이때 지워지고 아래에서 다시 채워진다.
                    redisUserInfoService.logOutAllDevices(m.getId());
                    memberCacheRefresher.refreshAfterCommit(m.getId());
                });
    }

    @Transactional
    public void delete(Member member) {
        memberRepository.delete(member);
    }

    /**
     * 본인 자신의 기존 ciHash는 중복으로 취급하지 않는다 — 그렇지 않으면 CI가 바뀌지 않은 정상적인
     * 본인인증 재시도(전화번호 변경 등으로 재인증하지만 CI 자체는 동일한 경우)까지 막히게 된다.
     */
    public void checkDuplicateCi(String ciHash, Long memberId) {
        if (memberRepository.existsByCiHashAndIdNot(ciHash, memberId)) {
            throw new ResourceConflictException("이미 본인인증이 완료된 계정이 존재합니다.");
        }
    }

    /**
     * 본인인증 결과 반영 — 호출부({@code IdentityVerificationService#verifyIdentity})가 detached
     * 회원에 도메인 메서드({@link Member#updateVerificationInfo})를 메모리상으로 적용한 뒤 넘긴다. 그 결과
     * 값만 벌크 UPDATE로 쓰므로 회원을 다시 조회하지 않는다. 호출부 트랜잭션 안에서만 호출한다.
     */
    public void updateVerificationInfo(Member member) {
        memberRepository.updateVerificationInfo(member.getId(), member.getPhoneNumber(), member.getName(),
                member.getYear(), member.getMonth(), member.getDay(), member.getGender(), member.getCiHash(),
                member.getAuthCheck(), member.getAuthCheckAt(), LocalDateTime.now());
    }

    /** 재인증으로 실명이 바뀐 회원의 계좌 인증 완료 플래그를 되돌린다 — 호출부 트랜잭션 안에서만 호출한다. */
    public void resetBusinessAuthCompleted(Long memberId) {
        memberRepository.resetBusinessAuthCompleted(memberId, LocalDateTime.now());
    }

    /** 이메일 찾기 — CI 해시로 회원을 조회한다. */
    public Optional<Member> findByCiHash(String ciHash) {
        return memberRepository.findByCiHash(ciHash);
    }

    /** 알림 발송 전 필터링용 — 주어진 id 중 주문 관련 알림 수신을 켜둔 회원 id만 반환. */
    public Set<Long> findOrderNotificationEnabledMemberIds(List<Long> ids) {
        if (ids.isEmpty()) return Set.of();
        return new HashSet<>(memberRepository.findIdByIdInAndOrderNotificationEnabledTrue(ids));
    }
}

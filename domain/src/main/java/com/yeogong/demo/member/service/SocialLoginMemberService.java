package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.exception.MailAuthError;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.security.dtos.OAuth2Response;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 앱 소셜 로그인({@code SocialAuthService#login})의 DB 구간만 담당한다 — provider 토큰 검증/교환(외부
 * HTTP)은 {@code SocialAuthService}가 트랜잭션 밖에서 끝내고, 검증된 프로필만 넘겨받아 회원 조회/생성/복구와
 * 로그인 기록을 한 트랜잭션으로 처리한다. 예전엔 login() 전체가 @Transactional이라 provider 응답을 기다리는
 * 동안 DB 커넥션을 붙잡고 있었다.
 *
 * <p>같은 빈 안에서 트랜잭션 메서드를 부르면 프록시를 우회하므로 self-injection 대신 별도 빈으로 분리했다.
 * 회원 조회/생성 규칙은 {@code CustomOAuth2Service}(브라우저 리다이렉트 기반 oauth2Login 흐름)와 동일하게
 * 맞춰뒀다 — 두 흐름이 만들어내는 회원 데이터가 어긋나지 않도록 하기 위함이다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SocialLoginMemberService {

    private final MemberPort memberPort;
    private final MailService mailService;

    /**
     * 회원을 식별(없으면 생성)하고 마지막 로그인 시각과 provider refresh_token을 갱신한다.
     * 조회한 회원이 이미 이 트랜잭션의 영속성 컨텍스트에 있으므로 재조회 없이 도메인 메서드로 바로 갱신한다.
     */
    @Transactional
    public Member resolveAndRecordLogin(OAuth2Response profile, String refreshTokenToStore) {
        Member member = resolveMember(profile);
        member.updateLastLoginAt();
        // null/blank는 Member.updateProviderRefreshToken이 무시하므로 값이 없을 때(구글의
        // 재동의 없는 재로그인 등) 기존 저장값이 지워지지 않는다.
        member.updateProviderRefreshToken(refreshTokenToStore);
        return member;
    }

    // 패키지 접근 — SocialLoginMemberServiceTest가 로그인 기록 갱신을 거치지 않고 회원 식별 규칙만
    // 직접 테스트할 수 있도록 가시성을 넓혀둔다.
    Member resolveMember(OAuth2Response profile) {
        // 1차: provider 계정 자체(loginType+providerId)로 식별 — 이메일보다 더 정확한 동일 계정 판별 기준.
        // 2차: 1차에서 못 찾았을 때만 이메일로 폴백(이메일 기준 중복 가입 방지·계정 충돌 감지용).
        // 이메일로 찾은 계정의 제공자가 다르면 assertSocialLoginAllowed가 거부한다.
        Optional<Member> existing = memberPort.findByLoginTypeAndProviderId(profile.getProvider(), profile.getProviderId());
        if (existing.isEmpty()) {
            existing = memberPort.findByEmail(profile.getEmail());
        }
        if (existing.isPresent()) {
            return validateExistingMember(existing.get(), profile.getProvider());
        }
        log.info("기존에 없는 {}-{}가 로그인 시도", profile.getProvider(), profile.getEmail());
        return createMember(profile);
    }

    private Member validateExistingMember(Member member, LoginType provider) {
        member.assertSocialLoginAllowed(provider);
        if (member.isFrozen()) {
            // 메일 발송 자체는 비동기라 트랜잭션 롤백과 무관하게 나간다 — 휴면 해제 안내는 롤백 여부와
            // 상관없이 보내야 하는 메일이라 그대로 둔다.
            mailService.sendFrozenAuthCode(member.getEmail());
            throw new MailAuthError(MailAuthError.FROZEN_MESSAGE);
        }
        return member;
    }

    private Member createMember(OAuth2Response profile) {
        // year/month/day, gender는 의도적으로 채우지 않는다 — PortOne 본인인증(checkAuth)이
        // 검증된 값으로 채우는 영역이라, provider가 자기신고 형태로 주는 값과 겹치면 안 된다.
        Member newMember = Member.builder()
                .email(profile.getEmail())
                .nickName(profile.getNickName())
                .profileUrl(profile.getProfileUrl())
                .providerId(profile.getProviderId())
                .loginType(profile.getProvider())
                .memberType(MemberType.AUDIENCE)
                .emailWhiteList(EmailWhiteList.NONE)
                .memberStatus(MemberStatus.COMPLETE)
                .build();

        return memberPort.saveMember(newMember);
    }
}

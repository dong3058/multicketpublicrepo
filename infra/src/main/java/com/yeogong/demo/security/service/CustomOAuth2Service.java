package com.yeogong.demo.security.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.exception.MailAuthError;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.security.dtos.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Slf4j
public class CustomOAuth2Service extends DefaultOAuth2UserService {

    private final MemberPort memberPort;
    private final MailService mailService;

    public CustomOAuth2Service(MemberPort memberPort, MailService mailService) {
        this.memberPort = memberPort;
        this.mailService = mailService;
    }

    @Override
    public OAuth2User loadUser(OAuth2UserRequest userRequest) throws OAuth2AuthenticationException {
        // super.loadUser()가 provider에 실제 네트워크 호출을 하기 전에 먼저 찍는다 — 이 로그가 없다면
        // OAuth2 콜백 리다이렉트 자체가 서버까지 안 닿고 있다는 뜻이다.
        log.info("[OAuth2 로그인] 요청 수신 - registrationId={}", userRequest.getClientRegistration().getRegistrationId());
        OAuth2User userData = super.loadUser(userRequest);

        String registrationId = userRequest.getClientRegistration().getRegistrationId();
        OAuth2Response response = createOAuth2Response(registrationId, userData);

        if (response == null) {
            // loadUser는 OAuth2 로그인 필터 체인 안에서 호출된다 — AuthenticationException이 아닌
            // RuntimeException을 던지면 CustomOAuth2LoginFailer가 못 가로채고 필터 체인 밖으로 그대로
            // 새어나가 500이 된다(메시지 없음). 반드시 OAuth2AuthenticationException으로 던져야 한다.
            throw new OAuth2AuthenticationException("지원하지 않는 OAuth2 provider 응답입니다: " + registrationId);
        }

        return resolveMember(response);
    }

    /**
     * provider 응답(response)만으로 회원을 조회/생성하는 부분을 {@link #loadUser}에서 분리했다 — {@code loadUser}는
     * {@code super.loadUser}가 실제 provider에 네트워크 호출을 하기 때문에 단위 테스트가 어렵지만, 이 메서드는
     * {@link OAuth2Response}만 있으면 되므로 테스트 더블로 직접 검증할 수 있다.
     */
    OAuth2User resolveMember(OAuth2Response response) {
        log.info("{}-유저가 로그인 시도", response.getProvider());
        // 1차: provider 계정 자체(loginType+providerId)로 식별 — 이메일보다 더 정확한 동일 계정 판별 기준.
        // 2차: 1차에서 못 찾았을 때만 이메일로 폴백(이메일 기준 중복 가입 방지·계정 충돌 감지용).
        // 이메일로 찾은 계정의 제공자가 다르면 assertSocialLoginAllowed가 거부한다.
        Optional<Member> member = memberPort.findByLoginTypeAndProviderId(response.getProvider(), response.getProviderId());
        if (member.isEmpty()) {
            member = memberPort.findByEmail(response.getEmail());
        }

        if (member.isPresent()) {
            Member resolved = member.get();
            resolved.assertSocialLoginAllowed(response.getProvider());
            if (resolved.isFrozen()) {
                mailService.sendFrozenAuthCode(resolved.getEmail());
                throw new MailAuthError(MailAuthError.FROZEN_MESSAGE);
            }
            return whenExistMember(resolved, response.getProvider());
        }
        log.info("기존에 없는 {}-{}가 로그인 시도", response.getProvider(), response.getEmail());
        return whenNotExistMember(response);
    }

    private OAuth2User whenExistMember(Member member, LoginType provider) {
        log.info("기존에 존재하는 {}-{} 가 로그인 시도", provider, member.getEmail());
        return CustomOAuth2User.builder()
                .id(member.getId())
                .member(member)
                .email(member.getEmail())
                .build();
    }

    @Transactional
    protected OAuth2User whenNotExistMember(OAuth2Response response) {

        // year/month/day, gender는 의도적으로 채우지 않는다 — PortOne 본인인증(checkAuth)이
        // 검증된 값으로 채우는 영역이라, provider가 자기신고 형태로 주는 값과 겹치면 안 된다.
        Member newMember = Member.builder()
                .email(response.getEmail())
                .nickName(response.getNickName())
                .profileUrl(response.getProfileUrl())
                .providerId(response.getProviderId())
                .loginType(response.getProvider())
                .memberType(MemberType.AUDIENCE)
                .emailWhiteList(EmailWhiteList.NONE)
                .memberStatus(MemberStatus.COMPLETE)
                .build();

        newMember = memberPort.saveMember(newMember);
        log.info("[OAuth2 로그인] 신규 회원가입 완료 - memberId={}, provider={}, email={}",
                newMember.getId(), newMember.getLoginType(), newMember.getEmail());
        return CustomOAuth2User.builder()
                .id(newMember.getId())
                .member(newMember)
                .email(newMember.getEmail())
                .build();
    }

    private OAuth2Response createOAuth2Response(String registrationId, OAuth2User userData) {
        return switch (registrationId) {
            case "google" -> new GoogleResponse(userData.getAttributes());
            case "kakao"  -> new KakaoResponse(userData.getAttributes());
            default       -> new NaverResponse(userData.getAttributes());
        };
    }
}

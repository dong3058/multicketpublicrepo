package com.yeogong.demo.security.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.exception.MailAuthError;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.security.dtos.AppleResponse;
import com.yeogong.demo.security.dtos.CustomOAuth2User;
import com.yeogong.demo.security.dtos.OAuth2Response;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 애플(OIDC)용 브라우저 리다이렉트 로그인 서비스 — {@link CustomOAuth2Service}(구글/카카오/네이버, 순수
 * OAuth2)와 병렬 구조다. 애플은 REST userinfo 엔드포인트가 없기 때문에 {@code userService}가 아니라
 * {@code oidcUserService}로 등록해야 하고({@link com.yeogong.demo.config.web.SecurityConfig} 참고), 회원
 * 정보는 REST 호출 없이 {@code super.loadUser()}가 돌려주는 id_token 클레임에서 그대로 얻는다
 * (provider 설정에 user-info-uri를 일부러 비워둬서 REST 호출 자체가 발생하지 않는다).
 *
 * <p>회원 조회/생성 로직은 {@link CustomOAuth2Service}와 의도적으로 동일하게 맞춰뒀다 — 로그인 방식이
 * 갈라져도 만들어지는 회원 데이터는 어긋나지 않아야 하기 때문이다(기존에도 {@code SocialAuthService}가
 * 같은 패턴을 중복 구현하고 있다).</p>
 */
@Slf4j
public class CustomOidcOAuth2Service extends OidcUserService {

    private final MemberPort memberPort;
    private final MailService mailService;

    public CustomOidcOAuth2Service(MemberPort memberPort, MailService mailService) {
        this.memberPort = memberPort;
        this.mailService = mailService;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest userRequest) throws OAuth2AuthenticationException {
        OidcUser oidcUser = super.loadUser(userRequest);

        OAuth2Response response = new AppleResponse(oidcUser.getIdToken().getClaims());
        Member member = resolveMember(response);

        return CustomOAuth2User.builder()
                .id(member.getId())
                .member(member)
                .email(member.getEmail())
                .idToken(oidcUser.getIdToken())
                .build();
    }

    Member resolveMember(OAuth2Response response) {
        log.info("{}-유저가 로그인 시도", response.getProvider());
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
            return resolved;
        }
        log.info("기존에 없는 {}-{}가 로그인 시도", response.getProvider(), response.getEmail());
        return createMember(response);
    }

    @Transactional
    protected Member createMember(OAuth2Response response) {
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

        return memberPort.saveMember(newMember);
    }
}

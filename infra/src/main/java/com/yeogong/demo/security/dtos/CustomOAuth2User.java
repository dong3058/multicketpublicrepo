package com.yeogong.demo.security.dtos;

import com.yeogong.demo.member.domain.entity.Member;
import lombok.Builder;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 구글/카카오/네이버(순수 OAuth2)와 애플(OIDC) 로그인 principal을 하나로 통일하기 위해
 * {@link OidcUser}(= {@link OAuth2User}의 상위 인터페이스)를 구현한다. {@code idToken}은
 * 애플처럼 OIDC 흐름을 타는 provider({@link com.yeogong.demo.security.service.CustomOidcOAuth2Service})만
 * 채워 넣고, 그 외에는 null이다.
 */
@Getter
public class CustomOAuth2User implements OidcUser {
    private Long id;
    private String email;
    private Member member;
    private OidcIdToken idToken;

    @Builder
    public CustomOAuth2User(Long id, String email, Member member, OidcIdToken idToken) {
        this.id = id;
        this.email = email;
        this.member=member;
        this.idToken = idToken;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority(member.getMemberType().name()));
    }

    @Override
    public <A> A getAttribute(String name) {
        // getAttributes()가 항상 null이라(아래) OAuth2User의 기본 구현도 결국 null만 반환한다 —
        // OidcUser는 OAuth2User를 직접 구현하지 않아 `OAuth2User.super` 문법을 쓸 수 없어서 인라인했다.
        return null;
    }

    @Override
    public Map<String, Object> getAttributes() {
        return null;
    }

    @Override
    public Map<String, Object> getClaims() {
        return idToken != null ? idToken.getClaims() : Map.of();
    }

    @Override
    public OidcUserInfo getUserInfo() {
        // 애플은 REST userinfo 엔드포인트 자체가 없다 — id_token 클레임이 곧 사용자 정보다.
        return null;
    }

    @Override
    public OidcIdToken getIdToken() {
        return idToken;
    }

    // OAuth2AuthorizedClientService가 (제공자, 이 값)을 키로 provider 토큰을 저장한다 — 회원마다 달라야
    // 동시에 로그인한 다른 회원의 refresh_token을 덮어쓰지 않는다.
    @Override
    public String getName() {
        return String.valueOf(id);
    }
}

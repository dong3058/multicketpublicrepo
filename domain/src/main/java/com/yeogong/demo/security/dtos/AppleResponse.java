package com.yeogong.demo.security.dtos;

import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 애플은 구글/카카오/네이버와 달리 REST userinfo 엔드포인트가 없다 — id_token(JWT)의 클레임 자체가
 * 사용자 정보다. 브라우저 리다이렉트 흐름({@code CustomOidcOAuth2Service})은
 * Spring Security가 검증해 돌려준 id_token 클레임을, 클라이언트 SDK 토큰 흐름
 * ({@code com.yeogong.demo.member.service.SocialAuthService})은
 * {@code com.yeogong.demo.security.service.AppleIdentityTokenVerifier}가 자체 검증한 id_token 클레임을
 * 그대로 이 클래스에 넘긴다.
 *
 * <p>이름(name)은 애플이 최초 인가 시 폼 데이터로 단 한 번만 내려주고 id_token에는 절대 포함하지 않는다
 * (재로그인 시에도 마찬가지) — 그래서 다른 provider와 달리 닉네임은 항상 랜덤 값으로 채워진다.
 * 프로필 이미지도 애플은 아예 제공하지 않는다.</p>
 */
public class AppleResponse implements OAuth2Response {

    private final Map<String, Object> claims;

    public AppleResponse(Map<String, Object> claims) {
        this.claims = claims;
    }

    @Override
    public LoginType getProvider() {
        return LoginType.APPLE;
    }

    @Override
    public String getEmail() {
        return (String) claims.get("email");
    }

    @Override
    public String getNickName() {
        // id_token에 이름 클레임이 없다 — 애플 로그인은 항상 랜덤 닉네임으로 가입되고, 이후 회원이 직접 수정해야 한다.
        return UUID.randomUUID().toString();
    }

    @Override
    public Gender getGender() {
        return Gender.NONE;
    }

    @Override
    public List<Integer> getBirthInfo() {
        return List.of();
    }

    @Override
    public String getProfileUrl() {
        return null;
    }

    @Override
    public String getProviderId() {
        return (String) claims.get("sub");
    }
}

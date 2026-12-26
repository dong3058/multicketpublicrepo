package com.yeogong.demo.member.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.MemberResponse;
import com.yeogong.demo.member.dto.SocialLoginRequest;
import com.yeogong.demo.member.dto.SocialLoginResponse;
import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.security.dtos.AppleResponse;
import com.yeogong.demo.security.dtos.GoogleResponse;
import com.yeogong.demo.security.dtos.KakaoResponse;
import com.yeogong.demo.security.dtos.NaverResponse;
import com.yeogong.demo.security.dtos.OAuth2Response;
import com.yeogong.demo.security.service.AppleIdentityTokenVerifier;
import com.yeogong.demo.security.service.AppleTokenExchangeClient;
import com.yeogong.demo.security.service.CustomOAuth2Service;
import com.yeogong.demo.security.service.GoogleTokenExchangeClient;
import com.yeogong.demo.security.service.KakaoAppTokenVerifier;
import com.yeogong.demo.security.service.NaverTokenRefreshClient;
import com.yeogong.demo.util.jwt.JwtUtility;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 프론트/앱이 provider SDK(구글/카카오/네이버)로 직접 로그인해 발급받은 토큰을 서버로 넘기면,
 * 그 토큰이 실제로 유효한지 provider에게 조회한 뒤 자체 access token을 발급해 돌려주는 흐름을 담당한다.
 *
 * <p>{@link CustomOAuth2Service}(브라우저 리다이렉트 기반 oauth2Login 흐름)와 회원 조회/생성 규칙을
 * 동일하게 맞춰뒀다 — 두 흐름이 만들어내는 회원 데이터가 어긋나지 않도록 하기 위함이다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SocialAuthService {

    private final SocialLoginMemberService socialLoginMemberService;
    private final JwtUtility jwtUtility;
    private final MemberAuthStore redisUserInfoService;
    private final ObjectMapper objectMapper;
    private final AppleIdentityTokenVerifier appleIdentityTokenVerifier;
    private final GoogleTokenExchangeClient googleTokenExchangeClient;
    private final AppleTokenExchangeClient appleTokenExchangeClient;
    private final KakaoAppTokenVerifier kakaoAppTokenVerifier;
    private final NaverTokenRefreshClient naverTokenRefreshClient;

    /**
     * 트랜잭션을 걸지 않는다 — provider 토큰 검증/교환(외부 HTTP)은 DB 커넥션 없이 먼저 끝내고, DB 구간
     * (회원 식별/생성/복구 + 로그인 기록)만 {@link SocialLoginMemberService#resolveAndRecordLogin}의
     * 트랜잭션으로 묶는다. JWT 발급과 Redis 세션 캐싱은 그 트랜잭션이 커밋된 뒤에 실행된다.
     */
    public SocialLoginResponse login(SocialLoginRequest request) {
        // provider 토큰 검증(외부 HTTP 호출)보다 먼저 찍는다 — 이 로그가 없다면 앱에서 보낸 요청이
        // 서버까지 안 닿고 있다는 뜻이다.
        log.info("[소셜 로그인] 요청 수신 - provider={}", request.provider());
        ResolvedProviderTokens tokens = resolveProviderTokens(
                request.provider(), request.providerToken(), request.providerRefreshToken());
        OAuth2Response profile = toOAuth2Response(request.provider(), tokens.attributes());

        if (profile.getEmail() == null) {
            throw new NonMemberException("provider로부터 이메일 정보를 확인할 수 없습니다");
        }

        log.info("{}-유저가 토큰 기반 로그인 시도", request.provider());
        Member member = socialLoginMemberService.resolveAndRecordLogin(profile, tokens.refreshTokenToStore());

        String accessToken = jwtUtility.genAccessToken(member.getId());
        String refreshToken = jwtUtility.genRefreshToken(member.getId());
        MemberResponse memberResponse = new MemberResponse(member);

        cacheLoginSession(member.getId(), member, refreshToken);

        log.info("{} 유저에 대한 토큰 기반 로그인이 정상적으로 되었습니다", member.getEmail());
        // 웹/앱 전송 방식 분기(Authorization 헤더+쿠키 vs body)는 이 서비스가 아니라 호출부인
        // SocialAuthController가 담당한다 — 여기서는 항상 access·refresh를 모두 채워서 반환한다.
        return new SocialLoginResponse(accessToken, refreshToken, memberResponse);
    }

    // JwtAuthFilter.getMemberInfo()가 이 캐시를 Member.class로 역직렬화하므로 Member 엔티티 원본을 캐싱한다.
    private void cacheLoginSession(Long memberId, Member member, String refreshToken) {
        try {
            redisUserInfoService.setLoginUserInfo(
                    memberId, objectMapper.writeValueAsString(member), refreshToken);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("로그인 정보 캐싱 중 오류가 발생했습니다", e);
        }
    }

    // ── provider 토큰 검증/교환 ──────────────────────────────────────────
    // 클라이언트가 넘긴 providerToken을 provider에게 던져 진위/유효성을 확인하고, 필요하면(구글/애플)
    // 코드를 토큰으로 교환해 refresh_token까지 얻는다. 각 provider 응답 스펙에 맞춰 파싱하는
    // GoogleResponse/KakaoResponse/NaverResponse/AppleResponse(브라우저 리다이렉트 로그인과 동일 DTO)는
    // 그대로 재사용한다.

    /** provider별 속성(attributes)과, 저장해야 할 refresh_token(없으면 null)을 함께 반환한다. */
    record ResolvedProviderTokens(Map<String, Object> attributes, String refreshTokenToStore) {
    }

    ResolvedProviderTokens resolveProviderTokens(LoginType provider, String providerToken, String clientRefreshToken) {
        return switch (provider) {
            // 카카오는 SDK가 access_token(+선택적으로 refresh_token)을 그대로 주므로 교환이 필요 없다 —
            // 우리 앱에 발급된 토큰인지만 확인하고 clientRefreshToken을 그대로 통과시킨다.
            case KAKAO -> {
                kakaoAppTokenVerifier.verify(providerToken);
                yield new ResolvedProviderTokens(fetchKakaoAttributes(providerToken), clientRefreshToken);
            }
            // 네이버는 access_token의 발급 앱을 조회할 방법이 없다 — 클라이언트가 준 providerToken은 믿지 않고,
            // refresh_token을 우리 앱 정보로 갱신해 받은 access_token으로만 사용자를 식별한다.
            case NAVER -> {
                NaverTokenRefreshClient.NaverTokenResponse refreshed = naverTokenRefreshClient.refresh(clientRefreshToken);
                yield new ResolvedProviderTokens(fetchNaverAttributes(refreshed.accessToken()), refreshed.refreshToken());
            }
            // 구글/애플은 providerToken이 access_token이 아니라 1회용 code(serverAuthCode/authorizationCode)다
            // — 서버가 직접 토큰 엔드포인트로 교환해야 refresh_token을 얻을 수 있다.
            case GOOGLE -> {
                GoogleTokenExchangeClient.GoogleTokenResponse exchanged = googleTokenExchangeClient.exchange(providerToken);
                yield new ResolvedProviderTokens(fetchGoogleAttributes(exchanged.accessToken()), exchanged.refreshToken());
            }
            case APPLE -> {
                AppleTokenExchangeClient.AppleTokenResponse exchanged = appleTokenExchangeClient.exchange(providerToken);
                // 애플은 REST userinfo 엔드포인트가 없다 — 교환 응답의 id_token을 애플 공개키(JWKS)로
                // 서명 검증해서 클레임을 바로 사용자 정보로 쓴다(과거 클라이언트가 직접 준 identityToken을
                // 검증하던 경로와 검증기는 동일, 입력만 서버가 교환한 id_token으로 바뀌었다).
                yield new ResolvedProviderTokens(appleIdentityTokenVerifier.verify(exchanged.idToken()), exchanged.refreshToken());
            }
            case LOCAL -> throw new IllegalArgumentException("LOCAL은 소셜 로그인 provider가 아닙니다");
        };
    }

    private OAuth2Response toOAuth2Response(LoginType provider, Map<String, Object> attributes) {
        return switch (provider) {
            case GOOGLE -> new GoogleResponse(attributes);
            case KAKAO -> new KakaoResponse(attributes);
            case NAVER -> new NaverResponse(attributes);
            case APPLE -> new AppleResponse(attributes);
            case LOCAL -> throw new IllegalArgumentException("LOCAL은 소셜 로그인 provider가 아닙니다");
        };
    }

    private Map<String, Object> fetchGoogleAttributes(String providerToken) {
        RestClient restClient = RestClient.create();
        return restClient.get()
                .uri("https://www.googleapis.com/oauth2/v3/userinfo")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    log.warn("구글 토큰 검증 실패 - status: {}, body: {}", res.getStatusCode(), readErrorBody(res));
                    throw new NonMemberException("구글 토큰 검증에 실패했습니다");
                })
                .body(new ParameterizedTypeReference<Map<String, Object>>() {});
    }

    private Map<String, Object> fetchKakaoAttributes(String providerToken) {
        RestClient restClient = RestClient.create();
        return restClient.get()
                .uri("https://kapi.kakao.com/v2/user/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    log.warn("카카오 토큰 검증 실패 - status: {}, body: {}", res.getStatusCode(), readErrorBody(res));
                    throw new NonMemberException("카카오 토큰 검증에 실패했습니다");
                })
                .body(new ParameterizedTypeReference<Map<String, Object>>() {});
    }

    private Map<String, Object> fetchNaverAttributes(String providerToken) {
        RestClient restClient = RestClient.create();
        return restClient.get()
                .uri("https://openapi.naver.com/v1/nid/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    log.warn("네이버 토큰 검증 실패 - status: {}, body: {}", res.getStatusCode(), readErrorBody(res));
                    throw new NonMemberException("네이버 토큰 검증에 실패했습니다");
                })
                .body(new ParameterizedTypeReference<Map<String, Object>>() {});
    }

    // provider 에러 응답 본문을 로깅용으로 읽어온다 — 읽기 자체가 실패해도(스트림 소진 등) 로깅 실패로
    // 인해 원래 예외(NonMemberException) 처리가 막히면 안 되므로 예외를 삼키고 대체 문구를 남긴다.
    private String readErrorBody(ClientHttpResponse res) {
        try {
            return StreamUtils.copyToString(res.getBody(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "(응답 본문을 읽을 수 없음: " + e.getMessage() + ")";
        }
    }
}

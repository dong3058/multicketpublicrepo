package com.yeogong.demo.security.service;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.RemoteJWKSet;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import com.yeogong.demo.exception.NonMemberException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URL;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 애플이 서명한 id_token(JWT)을 서버가 직접 검증하는 쪽 — {@link com.yeogong.demo.member.service.SocialAuthService}의
 * 구글/카카오/네이버가 각자 provider REST API를 호출해 토큰을 검증하는 것과 달리, 애플은 REST
 * userinfo 엔드포인트가 없어 애플의 공개키(JWKS)로 JWT 서명 자체를 검증하는 방식이다. 두 흐름에서
 * 재사용된다:
 * <ul>
 *     <li>클라이언트 SDK 방식(§4) — 네이티브 앱이 넘긴 authorizationCode를
 *     {@link AppleTokenExchangeClient}로 교환한 응답의 id_token</li>
 *     <li>과거 identityToken 직접 검증 경로(폐기됨) — task.md 4번으로 authorizationCode 교환 방식으로
 *     전환하며 대체됨</li>
 * </ul>
 *
 * <p>code 발급 출처(브라우저 Services ID vs 네이티브 앱 Bundle ID)에 따라 id_token의 aud 클레임 값이
 * 다르므로, 단일 값이 아니라 {@code apple.allowed-audiences}(콤마 구분 목록, Services ID + Bundle ID)
 * 중 하나라도 일치하면 통과시킨다.</p>
 */
@Slf4j
@Component
public class AppleIdentityTokenVerifier {

    private static final String APPLE_ISSUER = "https://appleid.apple.com";
    private static final String APPLE_JWKS_URL = "https://appleid.apple.com/auth/keys";

    private final DefaultJWTProcessor<SecurityContext> jwtProcessor;
    private final Set<String> allowedAudiences;

    // TODO: apple.allowed-audiences(APPLE_ALLOWED_AUDIENCES) — Apple Developer 콘솔에서 Services ID/
    // Bundle ID 발급 후 콤마 구분으로 채워야 한다("service-id,bundle-id").
    public AppleIdentityTokenVerifier(@Value("${apple.allowed-audiences:}") String allowedAudiencesCsv)
            throws java.net.MalformedURLException {
        this.allowedAudiences = Arrays.stream(allowedAudiencesCsv.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toUnmodifiableSet());

        JWKSource<SecurityContext> keySource = new RemoteJWKSet<>(new URL(APPLE_JWKS_URL));
        JWSVerificationKeySelector<SecurityContext> keySelector =
                new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, keySource);

        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(keySelector);
        processor.setJWTClaimsSetVerifier(new DefaultJWTClaimsVerifier<>(
                new JWTClaimsSet.Builder().issuer(APPLE_ISSUER).build(),
                Set.of("sub", "exp", "iat")));
        this.jwtProcessor = processor;
    }

    public Map<String, Object> verify(String identityToken) {
        try {
            JWTClaimsSet claims = jwtProcessor.process(identityToken, null);
            if (!allowedAudiences.isEmpty()
                    && claims.getAudience().stream().noneMatch(allowedAudiences::contains)) {
                throw new NonMemberException("애플 토큰 검증에 실패했습니다");
            }
            return claims.getClaims();
        } catch (NonMemberException e) {
            throw e;
        } catch (Exception e) {
            log.info("애플 identityToken 검증 실패: {}", e.getMessage());
            throw new NonMemberException("애플 토큰 검증에 실패했습니다");
        }
    }
}

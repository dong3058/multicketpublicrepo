package com.yeogong.demo.security.service;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;

/**
 * 애플은 다른 provider와 달리 고정된 client-secret을 지원하지 않는다 — 토큰 교환 시마다
 * ES256으로 서명한 JWT를 즉석에서 만들어 client_secret 자리에 넣어야 한다(Apple 공식 문서상 최대
 * 6개월까지 유효하게 만들 수 있지만, 여기서는 토큰 요청 직전에 매번 새로 생성하므로 짧게 잡는다).
 * 생성된 값은 {@link AppleAwareAuthorizationCodeGrantRequestEntityConverter}가 토큰 요청 직전에
 * {@code application-dev.yaml}에 등록된 자리표시자 client-secret을 대체하는 데 쓰인다.
 *
 * <p>team-id/key-id/private-key는 Apple Developer 콘솔에서 "Sign in with Apple" 키를 발급해야
 * 얻을 수 있는 값이라 아직 미정이다 — {@code apple.team-id}/{@code apple.key-id}/{@code apple.private-key}
 * 환경변수가 채워지기 전까지는 애플 로그인(브라우저 리다이렉트 방식)을 실제로 호출하면 이 클래스가
 * 예외를 던진다. TODO: 값 발급 후 배포 환경변수로 채워넣을 것.</p>
 */
public class AppleClientSecretGenerator {

    private static final String APPLE_AUDIENCE = "https://appleid.apple.com";

    private final String teamId;
    // Services ID(apple.service-id) — registration.apple.client-id와 동일 값. 네이티브 앱 Bundle ID(apple.bundle-id)와는 다르다.
    private final String serviceId;
    private final String keyId;
    private final String privateKeyPem;

    public AppleClientSecretGenerator(String teamId, String serviceId, String keyId, String privateKeyPem) {
        this.teamId = teamId;
        this.serviceId = serviceId;
        this.keyId = keyId;
        this.privateKeyPem = privateKeyPem;
    }

    public String generate() {
        try {
            Instant now = Instant.now();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(teamId)
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(now.plus(5, ChronoUnit.MINUTES)))
                    .audience(APPLE_AUDIENCE)
                    .subject(serviceId)
                    .build();

            SignedJWT signedJWT = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(keyId).build(),
                    claims);
            signedJWT.sign(new ECDSASigner(loadPrivateKey()));
            return signedJWT.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(
                    "애플 client_secret(JWT) 생성에 실패했습니다 — apple.team-id/key-id/private-key 환경변수를 확인하세요", e);
        }
    }

    private ECPrivateKey loadPrivateKey() throws Exception {
        String cleaned = privateKeyPem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        byte[] der = Base64.getDecoder().decode(cleaned);
        KeyFactory keyFactory = KeyFactory.getInstance("EC");
        return (ECPrivateKey) keyFactory.generatePrivate(new PKCS8EncodedKeySpec(der));
    }
}

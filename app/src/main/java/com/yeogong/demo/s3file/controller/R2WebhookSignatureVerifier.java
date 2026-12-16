package com.yeogong.demo.s3file.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;

/**
 * R2 이벤트를 중계하는 Worker의 웹훅 서명을 검증한다.
 *
 * <p>Worker는 {@code HMAC-SHA256(비밀키, timestamp + "." + rawBody)}를 소문자 hex로 인코딩해
 * {@code X-Webhook-Signature}에, 서명에 쓴 Unix 초 단위 시각을 {@code X-Webhook-Timestamp}에 담아 보낸다.
 * 예전처럼 비밀키 자체를 헤더로 보내 같은지만 비교하면, 헤더가 한 번이라도 노출되는 순간 아무 본문이나 위조할 수
 * 있다. 서명 방식은 비밀키가 전송되지 않고, 본문이 한 글자라도 바뀌면 서명이 달라진다.</p>
 *
 * <p>timestamp를 서명에 함께 넣고 ±{@value #ALLOWED_SKEW_SECONDS}초 밖이면 거부해, 가로챈 요청을 나중에 그대로
 * 다시 보내는 재전송 공격의 유효 기간을 5분으로 줄인다. 그 안에서의 재전송은 업로드 확인 처리
 * ({@code is_updated = true} 벌크 갱신)가 멱등이라 결과가 바뀌지 않는다. 시각은 Unix 초라 시간대가 없으므로
 * {@code LocalDateTime}이 아니라 {@link Clock#instant()}의 epoch 초로 비교한다.</p>
 */
@Component
public class R2WebhookSignatureVerifier {

    static final long ALLOWED_SKEW_SECONDS = 5 * 60;
    private static final String HMAC_SHA256 = "HmacSHA256";

    @Value("${cloudflare.r2.webhook-secret}")
    private String webhookSecret;

    // 테스트에서 고정 시각으로 바꿀 수 있도록 필드로 둔다.
    private Clock clock = Clock.systemUTC();

    /**
     * @return timestamp가 허용 범위 안이고 서명이 일치하면 true. 헤더 누락·형식 오류도 false다.
     */
    public boolean verify(String timestamp, String signature, String rawBody) {
        if (timestamp == null || signature == null || rawBody == null) {
            return false;
        }
        if (!isWithinAllowedSkew(timestamp)) {
            return false;
        }

        byte[] received;
        try {
            received = HexFormat.of().parseHex(signature.trim());
        } catch (IllegalArgumentException e) {
            return false;
        }
        byte[] expected = sign(timestamp + "." + rawBody);
        // 상수시간 비교 — 앞에서부터 몇 바이트가 맞는지 응답 시간으로 새지 않게 한다.
        return MessageDigest.isEqual(expected, received);
    }

    private boolean isWithinAllowedSkew(String timestamp) {
        long sentAt;
        try {
            sentAt = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException e) {
            return false;
        }
        long now = clock.instant().getEpochSecond();
        return Math.abs(now - sentAt) <= ALLOWED_SKEW_SECONDS;
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            // HmacSHA256은 모든 JDK 구현체가 필수로 제공하므로 도달하지 않는다.
            throw new IllegalStateException(e);
        }
    }
}

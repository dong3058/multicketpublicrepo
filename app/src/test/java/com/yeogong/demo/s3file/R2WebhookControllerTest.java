package com.yeogong.demo.s3file;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.s3file.controller.R2WebhookController;
import com.yeogong.demo.s3file.controller.R2WebhookSignatureVerifier;
import com.yeogong.demo.s3file.event.R2ObjectUploadEvent;
import com.yeogong.demo.s3file.service.R2UploadVerificationPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@DisplayName("R2WebhookController — Cloudflare R2 오브젝트 이벤트 웹훅 수신(HMAC-SHA256 서명 검증)")
class R2WebhookControllerTest {

    private static final String WEBHOOK_SECRET = "test-r2-webhook-secret";
    private static final long NOW_EPOCH_SECONDS = 1_790_000_000L;

    private R2UploadVerificationPublisher outboxEventPublisher;
    private R2WebhookController controller;

    @BeforeEach
    void setUp() {
        outboxEventPublisher = mock(R2UploadVerificationPublisher.class);

        R2WebhookSignatureVerifier verifier = new R2WebhookSignatureVerifier();
        ReflectionTestUtils.setField(verifier, "webhookSecret", WEBHOOK_SECRET);
        ReflectionTestUtils.setField(verifier, "clock",
                Clock.fixed(Instant.ofEpochSecond(NOW_EPOCH_SECONDS), ZoneOffset.UTC));

        controller = new R2WebhookController(outboxEventPublisher, verifier, new ObjectMapper());
    }

    private static String body(String action, String key) {
        String keyJson = key == null ? "null" : "\"" + key + "\"";
        return "{\"action\":\"" + action + "\",\"bucket\":\"b\",\"key\":" + keyJson + ",\"eventId\":\"evt-1\"}";
    }

    // Worker와 같은 방식: HMAC-SHA256(비밀키, timestamp + "." + rawBody) → 소문자 hex
    private static String sign(String secret, String timestamp, String rawBody) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(
                    mac.doFinal((timestamp + "." + rawBody).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private ResponseEntity<Void> sendSigned(String rawBody) {
        String timestamp = String.valueOf(NOW_EPOCH_SECONDS);
        return controller.handleObjectEvent(timestamp, sign(WEBHOOK_SECRET, timestamp, rawBody), rawBody);
    }

    @Nested
    @DisplayName("서명 검증 통과")
    class ValidSignature {

        @Test
        @DisplayName("업로드 액션이면 R2_OBJECT_UPLOAD 타입으로 outbox에 발행한다")
        void handlesUploadEvent() {
            ResponseEntity<Void> response = sendSigned(body("PutObject", "img/crew_profile/uuid.jpg"));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            verify(outboxEventPublisher).publish(
                    new R2ObjectUploadEvent("img/crew_profile/uuid.jpg", "evt-1"));
        }

        @Test
        @DisplayName("타임스탬프가 허용 범위(±5분) 경계 안이면 통과한다")
        void acceptsTimestampAtSkewBoundary() {
            String rawBody = body("PutObject", "img/crew_profile/uuid.jpg");
            String timestamp = String.valueOf(NOW_EPOCH_SECONDS - 300);

            ResponseEntity<Void> response =
                    controller.handleObjectEvent(timestamp, sign(WEBHOOK_SECRET, timestamp, rawBody), rawBody);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        @Test
        @DisplayName("업로드 액션이 아니면(DeleteObject 등) 무시하고 200만 반환한다")
        void ignoresNonUploadAction() {
            ResponseEntity<Void> response = sendSigned(body("DeleteObject", "some/key.jpg"));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            verifyNoInteractions(outboxEventPublisher);
        }

        @Test
        @DisplayName("key가 없으면 무시하고 200만 반환한다")
        void ignoresMissingKey() {
            ResponseEntity<Void> response = sendSigned(body("PutObject", null));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            verifyNoInteractions(outboxEventPublisher);
        }

        @Test
        @DisplayName("URL 인코딩된 key는 디코딩하여 발행한다")
        void decodesUrlEncodedKey() {
            sendSigned(body("PutObject", "img/crew%20profile/uuid.jpg"));

            verify(outboxEventPublisher).publish(
                    new R2ObjectUploadEvent("img/crew profile/uuid.jpg", "evt-1"));
        }

        @Test
        @DisplayName("서명은 맞지만 본문이 JSON이 아니면 400을 반환한다")
        void rejectsMalformedJson() {
            ResponseEntity<Void> response = sendSigned("not-a-json");

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            verifyNoInteractions(outboxEventPublisher);
        }
    }

    @Nested
    @DisplayName("서명 검증 실패 — 401, outbox 발행 없음")
    class InvalidSignature {

        private final String rawBody = body("PutObject", "img/crew_profile/uuid.jpg");
        private final String timestamp = String.valueOf(NOW_EPOCH_SECONDS);

        private void assertRejected(ResponseEntity<Void> response) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            verifyNoInteractions(outboxEventPublisher);
        }

        @Test
        @DisplayName("다른 비밀키로 만든 서명")
        void wrongSecret() {
            assertRejected(controller.handleObjectEvent(timestamp, sign("other-secret", timestamp, rawBody), rawBody));
        }

        @Test
        @DisplayName("서명 후 본문이 바뀐 경우")
        void tamperedBody() {
            String signature = sign(WEBHOOK_SECRET, timestamp, rawBody);
            String tampered = body("PutObject", "img/crew_profile/other.jpg");

            assertRejected(controller.handleObjectEvent(timestamp, signature, tampered));
        }

        @Test
        @DisplayName("서명에 쓴 것과 다른 타임스탬프를 헤더로 보낸 경우")
        void tamperedTimestamp() {
            String signature = sign(WEBHOOK_SECRET, timestamp, rawBody);

            assertRejected(controller.handleObjectEvent(String.valueOf(NOW_EPOCH_SECONDS - 1), signature, rawBody));
        }

        @Test
        @DisplayName("타임스탬프가 5분보다 오래된 경우(서명은 올바름)")
        void expiredTimestamp() {
            String old = String.valueOf(NOW_EPOCH_SECONDS - 301);

            assertRejected(controller.handleObjectEvent(old, sign(WEBHOOK_SECRET, old, rawBody), rawBody));
        }

        @Test
        @DisplayName("타임스탬프가 5분보다 미래인 경우(서명은 올바름)")
        void futureTimestamp() {
            String future = String.valueOf(NOW_EPOCH_SECONDS + 301);

            assertRejected(controller.handleObjectEvent(future, sign(WEBHOOK_SECRET, future, rawBody), rawBody));
        }

        @Test
        @DisplayName("타임스탬프가 Unix 초 숫자가 아닌 경우")
        void nonNumericTimestamp() {
            String iso = "2026-11-29T00:00:00";

            assertRejected(controller.handleObjectEvent(iso, sign(WEBHOOK_SECRET, iso, rawBody), rawBody));
        }

        @Test
        @DisplayName("서명이 hex 형식이 아닌 경우")
        void nonHexSignature() {
            assertRejected(controller.handleObjectEvent(timestamp, "not-hex!", rawBody));
        }

        @Test
        @DisplayName("서명 헤더가 없는 경우")
        void missingSignature() {
            assertRejected(controller.handleObjectEvent(timestamp, null, rawBody));
        }

        @Test
        @DisplayName("타임스탬프 헤더가 없는 경우")
        void missingTimestamp() {
            assertRejected(controller.handleObjectEvent(null, sign(WEBHOOK_SECRET, timestamp, rawBody), rawBody));
        }
    }
}

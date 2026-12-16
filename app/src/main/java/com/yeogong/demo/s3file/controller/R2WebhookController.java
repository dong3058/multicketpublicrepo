package com.yeogong.demo.s3file.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.s3file.dto.R2WebhookEventDto;
import com.yeogong.demo.s3file.event.R2ObjectUploadEvent;
import com.yeogong.demo.s3file.service.R2UploadVerificationPublisher;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Set;

@Tag(name = "R2 Webhook", description = "Cloudflare R2 오브젝트 이벤트 웹훅 수신 API")
@RestController
@RequiredArgsConstructor
@Slf4j
public class R2WebhookController {

    /**
     * 기존 S3 "ObjectCreated:*" 이벤트에 대응하는 R2 액션. DeleteObject, LifecycleDeletion 등은 무시한다.
     */
    private static final Set<String> UPLOAD_ACTIONS = Set.of(
            "PutObject", "CopyObject", "CompleteMultipartUpload"
    );

    private final R2UploadVerificationPublisher r2UploadVerificationPublisher;
    private final R2WebhookSignatureVerifier signatureVerifier;
    private final ObjectMapper objectMapper;

    @Operation(
            summary = "R2 오브젝트 이벤트 웹훅 수신",
            description = "Cloudflare R2 이벤트 알림을 중계하는 Worker가 호출합니다. " +
                    "X-Webhook-Timestamp(Unix 초)가 현재 시각 ±5분 안인지, X-Webhook-Signature가 " +
                    "HMAC-SHA256(비밀키, timestamp + \".\" + 원본 본문)의 hex 값과 같은지(상수시간 비교) 검증하며, " +
                    "하나라도 어긋나거나 헤더가 없으면 401을 반환합니다. 서명이 맞을 때만 본문을 JSON으로 파싱합니다. " +
                    "검증을 통과한 PutObject/CopyObject/CompleteMultipartUpload 액션만 오브젝트 key를 outbox 없이 " +
                    "업로드 검증 큐(r2.uploadVerification)에 바로 넣고, 이후 그 큐를 한 번에 한 건씩 소비하며 key로 " +
                    "파일을 내려받아 끝까지 디코딩해 검증합니다. 그 외 액션(DeleteObject 등)은 로그만 남기고 무시합니다."
    )
    @ApiResponse(responseCode = "200", description = "수신 처리 완료 (비업로드 액션·key 누락 시에도 200)")
    @ApiResponse(responseCode = "500", description = "업로드 검증 큐 적재를 브로커가 확인하지 않음 — 보낸 쪽이 다시 보내야 함")
    @ApiResponse(responseCode = "400", description = "서명은 맞지만 본문이 올바른 JSON이 아님")
    @ApiResponse(responseCode = "401", description = "서명/타임스탬프 헤더가 없거나, 타임스탬프가 ±5분 밖이거나, 서명이 일치하지 않음")
    @PostMapping(path = "/webhooks/r2/object-event", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> handleObjectEvent(
            @Parameter(description = "서명에 쓴 시각(Unix epoch 초, 밀리초 아님). 현재 시각 ±5분 밖이면 401",
                    example = "1764374400")
            @RequestHeader(value = "X-Webhook-Timestamp", required = false) String timestamp,
            @Parameter(description = "HMAC-SHA256(비밀키, timestamp + \".\" + 원본 본문)의 소문자 hex(64자)")
            @RequestHeader(value = "X-Webhook-Signature", required = false) String signature,
            // 실제 바인딩은 원본 문자열이지만, 문서에는 Worker가 보내는 JSON 모양을 보여준다.
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "Worker가 평탄화한 R2 이벤트. 서명한 문자열과 바이트 단위로 같아야 한다.",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = R2WebhookEventDto.class)))
            @RequestBody String rawBody) {

        // 본문을 DTO가 아니라 원본 문자열로 받는다 — 서명은 Worker가 보낸 바이트 그대로에 대해 계산된 것이라,
        // 먼저 역직렬화하면 공백·필드 순서가 달라져 같은 서명을 다시 만들 수 없다. 파싱은 검증 통과 뒤에만 한다.
        // 수신 여부 확인용 로그는 검증 전에 남기되, 검증 전 본문은 신뢰할 수 없으니 내용은 찍지 않는다.
        log.info("R2 웹훅 수신 - timestamp={}", timestamp);

        if (!signatureVerifier.verify(timestamp, signature, rawBody)) {
            log.warn("R2 웹훅 서명 검증 실패 - timestamp={}", timestamp);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        R2WebhookEventDto event;
        try {
            event = objectMapper.readValue(rawBody, R2WebhookEventDto.class);
        } catch (JsonProcessingException e) {
            log.warn("R2 웹훅 본문 파싱 실패(서명은 일치) - timestamp={}", timestamp);
            return ResponseEntity.badRequest().build();
        }
        log.info("R2 웹훅 검증 통과 - action={}, key={}, eventId={}",
                event.getAction(), event.getKey(), event.getEventId());

        if (event.getAction() == null || !UPLOAD_ACTIONS.contains(event.getAction())) {
            log.debug("R2 웹훅 무시(비업로드 액션): action={}, key={}, eventId={}",
                    event.getAction(), event.getKey(), event.getEventId());
            return ResponseEntity.ok().build();
        }

        if (event.getKey() == null || event.getKey().isBlank()) {
            log.warn("R2 웹훅 key 누락 - eventId={}", event.getEventId());
            return ResponseEntity.ok().build();
        }

        // 웹훅에는 함께 커밋할 DB 변경이 없어 outbox를 거치지 않고 업로드 검증 큐에 바로 넣는다. 브로커 확인을 받지 못하면
        // 예외로 5xx를 돌려줘 웹훅을 보낸 쪽이 다시 보내게 한다. 여기서 "정상 처리"는 큐 적재까지다 — 파일 검증과
        // S3File 갱신은 R2UploadVerificationListener → S3UploadVerificationService가 비동기로 한다.
        String decodedKey = decodeKey(event.getKey());
        try {
            r2UploadVerificationPublisher.publish(new R2ObjectUploadEvent(decodedKey, event.getEventId()));
        } catch (RuntimeException e) {
            log.error("R2 웹훅 처리 실패(업로드 검증 큐 적재 실패) - key={}, eventId={}", decodedKey, event.getEventId(), e);
            throw e;
        }
        log.info("R2 웹훅 처리 완료(업로드 검증 큐 적재) - key={}, eventId={}", decodedKey, event.getEventId());
        return ResponseEntity.ok().build();
    }

    private String decodeKey(String rawKey) {
        try {
            return URLDecoder.decode(rawKey, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("R2 웹훅 key 디코딩 실패, 원본 그대로 사용: {}", rawKey);
            return rawKey;
        }
    }
}

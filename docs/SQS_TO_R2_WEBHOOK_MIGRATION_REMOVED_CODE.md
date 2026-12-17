# SQS → R2 웹훅 전환 — 제거된 코드 아카이브

> 파일 위치: `docs/SQS_TO_R2_WEBHOOK_MIGRATION_REMOVED_CODE.md`
> 흐름 문서 아님 — 업로드 완료 통지를 SQS 폴링에서 R2 웹훅으로 바꾸며 삭제한 클래스·설정의 스냅샷 보관 전용(CLAUDE.md: "문서의 SQS 코드 확인 없이 부활 금지").
> 현재 동작 전체는 `docs/S3_UPLOAD_FLOW_DEV.md` §3·§3-1.

## 개요

| 항목 | 값 |
|---|---|
| 전환 전 | S3 `ObjectCreated` 이벤트 → SQS 큐 → `S3EventListener`가 배치(최대 10건) 폴링 |
| 전환 후 | R2 이벤트 → Cloudflare Queue → 중계 Worker → `POST /webhooks/r2/object-event` 1건씩 |
| 전환 계기 | `spring-cloud-aws-starter-sqs` 의존성이 이미 주석 처리된 상태에서 `S3EventListener`는 여전히 `@SqsListener`/`SqsAsyncClient`를 import해 `compileJava` 자체가 깨져 있었음(마이그레이션이 절반만 진행된 흔적) |
| 손대지 않은 부분 | presign 발급·soft-delete 로직(`S3Service`/`S3RepositoryAdvance`/`S3File`) — 업로드 "통지 방식"만 교체 |
| 2026-12-17 재확인 | `S3EventListener`/`S3EventDto`/`SqsAsyncClient`/`@SqsListener`/`batchSqsFactory` 현재 소스에 전부 없음(아래 코드는 모두 삭제된 시점의 스냅샷) |

## 구조 비교

```
[전: SQS 폴링]                           [후: R2 웹훅]
S3 버킷                                  R2 버킷
  │ ObjectCreated:* 이벤트                   │ 이벤트 알림
  ▼                                         ▼
SQS 큐 (s3-upload-queue)                 Cloudflare Queue
  │ 배치 폴링(최대 10건)                      │ 컨슈머 Worker가 평탄화
  ▼                                         ▼
S3EventListener.onBatch()                POST /webhooks/r2/object-event
  ├─ S3EventDto로 역직렬화                    │
  ├─ Records[].eventName                    ▼
  │   .startsWith("ObjectCreated") 필터   R2WebhookController.handleObjectEvent()
  ├─ key URL 디코딩                          (서명 검증은 이 전환 이후 별도로 추가됨
  └─ bulkMarkUpdated(keys) 벌크 UPDATE        — 아래 "이후 바뀐 사실" 참고)
                                               └─ S3Service.confirmUpload(key) 1건
```

## 제거된 소스 파일

| 파일 | 역할(전) | 대체 |
|---|---|---|
| `s3file/S3EventListener.java` — 제거됨 | SQS 배치 폴링 → `ObjectCreated:*` 필터 → 벌크 UPDATE | `R2WebhookController.handleObjectEvent()` + `S3Service.confirmUpload(key)` |
| `s3file/dto/S3EventDto.java` — 제거됨 | S3 이벤트 알림 원본 JSON(`Records[].s3.object.key`) 역직렬화 | `s3file/dto/R2WebhookEventDto.java`(Worker가 평탄화해 보낸 필드 그대로) |

### `S3EventListener.java` 삭제 시점 전문

```java
package com.yeogong.demo.s3file;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.s3file.dto.S3EventDto;
import io.awspring.cloud.sqs.annotation.SqsListener;
import io.awspring.cloud.sqs.config.SqsMessageListenerContainerFactory;
import io.awspring.cloud.sqs.listener.ListenerMode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.messaging.Message;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class S3EventListener {

    private final S3RepositoryAdvance s3RepositoryAdvance;
    private final ObjectMapper objectMapper;

    @Bean
    public SqsMessageListenerContainerFactory<Object> batchSqsFactory(SqsAsyncClient sqsAsyncClient) {
        return SqsMessageListenerContainerFactory.builder()
                .configure(options -> options
                        .listenerMode(ListenerMode.BATCH)
                        .maxMessagesPerPoll(10)
                        .maxConcurrentMessages(20)
                        .pollTimeout(Duration.ofSeconds(5))
                )
                .sqsAsyncClient(sqsAsyncClient)
                .build();
    }

    @Transactional
    @SqsListener(value = "${spring.cloud.aws.sqs.s3-upload-queue}", factory = "batchSqsFactory")
    public void onBatch(List<Message<String>> messages) {
        List<String> keys = new ArrayList<>();

        for (Message<String> msg : messages) {
            try {
                S3EventDto event = objectMapper.readValue(msg.getPayload(), S3EventDto.class);

                if (event.getRecords() == null || event.getRecords().isEmpty()) {
                    // S3 테스트 이벤트 등 Records가 없는 메시지 무시
                    continue;
                }

                for (S3EventDto.Record record : event.getRecords()) {
                    if (record.getEventName() == null || !record.getEventName().startsWith("ObjectCreated")) {
                        continue;
                    }
                    String key = URLDecoder.decode(
                            record.getS3().getObject().getKey(), StandardCharsets.UTF_8);
                    keys.add(key);
                }
            } catch (Exception e) {
                log.warn("S3 이벤트 파싱 실패 - messageId={}: {}",
                        msg.getHeaders().getId(), e.getMessage());
            }
        }

        if (keys.isEmpty()) return;

        int updated = s3RepositoryAdvance.bulkMarkUpdated(keys);
        log.info("S3 업로드 배치 확인 완료: 요청={}건, 업데이트={}건", keys.size(), updated);

    }
}
```

### `S3EventDto.java` 삭제 시점 전문

```java
package com.yeogong.demo.s3file.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class S3EventDto {

    @JsonProperty("Records")
    private List<Record> records;

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Record {
        private String eventName;
        private S3 s3;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class S3 {
        private S3Object object;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class S3Object {
        private String key;
        private Long size;
    }
}
```

## `S3Config.java`에서 제거된 죽은 코드

| 대상 | 상태 |
|---|---|
| `SqsAsyncClient` 빈 | 주석 처리된 채로 살아있던 적 없음(마이그레이션 중간 산물로 추정) — import까지 완전 삭제 |
| 같이 고친 버그 | `S3Presigner` 엔드포인트 오버라이드가 어느 yaml에도 존재한 적 없는 `spring.cloud.aws.url`을 참조 → `spring.cloud.aws.s3.endpoint`로 수정(기동 시점 해석 불가능한 플레이스홀더였음) |

```java
/*@Bean
public SqsAsyncClient sqsAsyncClient() {
    return SqsAsyncClient.builder()
            .region(Region.of(region))
            .credentialsProvider(
                    StaticCredentialsProvider.create(
                            AwsBasicCredentials.create(accessKey, secretKey)
                    )
            )
            .build();
}*/
```

## 설정값 변경

| 파일 | 변경 |
|---|---|
| `build.gradle` | 전환 당시엔 `//implementation 'io.awspring.cloud:spring-cloud-aws-starter-sqs'` 주석 줄만 유지(추가로 지운 것 없음) → **2026-12-17 재확인: 그 줄 자체가 이후 다른 변경에서 완전히 삭제됨, 현재 build.gradle에 sqs 흔적 없음** |
| `app/src/main/resources/application-dev.yaml` | `spring.cloud.aws.s3.endpoint` 하드코딩(`http://192.168.35.69:9000`) → `${S3_ENDPOINT_URL}`, `spring.cloud.aws.sqs.s3-upload-queue` 삭제, `cloudflare.r2.webhook-secret: ${R2_WEBHOOK_SECRET}` 추가. 재확인 결과 이 값 그대로 유지 중 |
| `app/src/main/resources/application-test.yaml` | gitignored라 이 워크트리에 파일 자체가 없어 재확인 불가. 전환 당시 기록: `spring.autoconfigure.exclude`의 `SqsAutoConfiguration` 우회 핫픽스(테스트 컨텍스트 로딩 시 `getQueueUrl(null)` NPE 회피) 블록 전체 삭제, `spring.cloud.aws.sqs.s3-upload-queue: multicketsqs` 삭제, `cloudflare.r2.webhook-secret: test-r2-webhook-secret` 추가, `s3.endpoint`는 로컬 MinIO 그대로 유지(S3 호환 API) |
| `docker-compose.yml` | `S3_UPLOAD_QUEUE_NAME` 제거(참조하는 코드가 없어짐), `S3_ENDPOINT_URL`/`R2_WEBHOOK_SECRET` 추가. 재확인 결과 84~89행 이 값 그대로 유지 중 |

## 테스트 코드 정리

`batchSqsFactory` 빈 삭제로 그 빈의 생성자 파라미터(`SqsAsyncClient`)를 채우던 `@MockBean`이 불필요해져 제거.

| 파일 | 지운 두 줄 |
|---|---|
| `performance/service/PerformanceRegisterIntegrationTest.java` | `import software.amazon.awssdk.services.sqs.SqsAsyncClient;` / `@MockBean private SqsAsyncClient sqsAsyncClient;` |
| `performance/service/PerformanceDeleteRollbackTest.java` | 〃 |
| `performance/repository/AdvancePerformanceRepositoryFilterTest.java` | 〃 |

## 이 문서 이후 바뀐 사실(2026-12-17 재확인 중 발견)

| 옛 기록 | 지금 |
|---|---|
| "웹훅 요청 검증 미적용 상태 — 누구나 엔드포인트 호출 가능" | `R2WebhookSignatureVerifier`가 HMAC-SHA256 서명 + 타임스탬프(±5분) 검증을 수행 중(`app/src/main/java/com/yeogong/demo/s3file/controller/R2WebhookSignatureVerifier.java`). 상세는 `docs/S3_UPLOAD_FLOW_DEV.md` §3 |

이 문서는 그 뒤로 갱신하지 않음 — 현재 웹훅 동작 전체는 `docs/S3_UPLOAD_FLOW_DEV.md`가 다룬다.

## 관련 파일

| 파일 | 상태 |
|---|---|
| `s3file/S3EventListener.java` | 제거됨(전문 위 코드 블록) |
| `s3file/dto/S3EventDto.java` | 제거됨(전문 위 코드 블록) |
| `s3file/controller/R2WebhookController.java` | 대체 구현(`docs/S3_UPLOAD_FLOW_DEV.md` §3) |
| `s3file/dto/R2WebhookEventDto.java` | 대체 DTO |
| `s3file/controller/R2WebhookSignatureVerifier.java` | 이 전환 이후 추가된 서명 검증(이 문서 범위 밖, 위 "이후 바뀐 사실") |
| `config/infra/S3Config.java` | `SqsAsyncClient` 빈 주석·import 제거, presign 엔드포인트 참조 키 수정 |
| `build.gradle` | sqs starter 의존성 주석 줄 제거(이후 완전 삭제됨) |
| `app/src/main/resources/application-dev.yaml` | `s3.endpoint`/`cloudflare.r2.webhook-secret` 현재 값 |
| `app/src/main/resources/application-test.yaml` | gitignored, 이 워크트리엔 없음(재확인 불가) |
| `docker-compose.yml` | `S3_ENDPOINT_URL`/`R2_WEBHOOK_SECRET` 추가, `S3_UPLOAD_QUEUE_NAME` 제거 |
| `performance/service/PerformanceRegisterIntegrationTest.java`, `PerformanceDeleteRollbackTest.java`, `performance/repository/AdvancePerformanceRepositoryFilterTest.java` | `@MockBean SqsAsyncClient` 제거 |

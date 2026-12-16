# SQS → R2 웹훅 전환 시 삭제된 코드 아카이브 (개인 학습용)

> 이 문서는 실제 작업 문서가 아니라 **"이전엔 이렇게 SQS로 구현했었다"를 나중에 다시 찾아볼 수 있도록 남긴 아카이브**다.
> `docs/S3_UPLOAD_FLOW_DEV.md`가 설명하던 3단계(`S3 버킷 →③ObjectCreated 이벤트→ SQS 큐 →④SqsListener→ DB`) 부분을
> Cloudflare R2 이벤트 알림을 중계하는 Worker의 웹훅 호출(`POST /webhooks/r2/object-event`)로 교체하면서, 관련
> 소스 파일 2개를 완전히 삭제하고 설정값 여러 곳을 정리했다. 새 구현은 `s3file/R2WebhookController.java` /
> `s3file/dto/R2WebhookEventDto.java` / `S3Service.confirmUpload()` 참고.

---

## 1. 왜 지웠나

- `build.gradle`에 `io.awspring.cloud:spring-cloud-aws-starter-sqs` 의존성이 이미 주석 처리되어 있었는데
  (`//implementation 'io.awspring.cloud:spring-cloud-aws-starter-sqs'`), `S3EventListener.java`는 여전히
  `@SqsListener`, `SqsAsyncClient`, `SqsMessageListenerContainerFactory`를 import하고 있어서 **`compileJava`가
  이미 깨져 있는 상태**였다(마이그레이션이 절반만 진행된 흔적).
- S3(SQS)와 R2(웹훅)는 "업로드 완료를 어떻게 통지받는가"만 다르고, presign 발급/삭제(soft-delete) 로직은 그대로
  재사용 가능해서 `S3Service`/`S3RepositoryAdvance`/`S3File` 엔티티 쪽은 손대지 않았다.

---

## 2. 삭제된 소스 파일

### 2-1. `src/main/java/com/yeogong/demo/s3file/S3EventListener.java` (전체 삭제)

SQS 큐를 배치로 폴링해서 `ObjectCreated:*` 이벤트만 골라 `s3_file.is_updated`를 벌크 업데이트하던 컴포넌트.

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

**대체:** `R2WebhookController.handleObjectEvent()` + `S3Service.confirmUpload(key)`.
배치(최대 10건) 대신 웹훅 호출 1건 = 이벤트 1건 처리로 단순화했다(Worker가 이미 큐 컨슈머 역할을 함).

### 2-2. `src/main/java/com/yeogong/demo/s3file/dto/S3EventDto.java` (전체 삭제)

AWS S3 이벤트 알림의 원본 JSON 구조(`Records[].eventName`, `Records[].s3.object.{key,size}`)를 그대로 옮긴 DTO.
R2 웹훅은 Worker가 미리 평탄화해서 보내주므로 이 중첩 구조가 필요 없어졌다.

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

**대체:** `s3file/dto/R2WebhookEventDto.java` — 평탄화된 필드(`action`, `bucket`, `key`, `size`, `eTag`,
`eventTime`, `eventId`)를 그대로 받는 단순 DTO.

---

## 3. `S3Config.java`에서 제거된 부분

`SqsAsyncClient` 빈은 이미 통째로 주석 처리되어 죽어있던 코드였다(살아있던 적 없이 마이그레이션 중간
산물이었던 것으로 보임). import까지 완전히 제거했다.

```java
// import software.amazon.awssdk.services.s3.S3AsyncClient;   ← 애초에 미사용
// import software.amazon.awssdk.services.sqs.SqsAsyncClient;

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

곁들여 고친 버그: `S3Presigner`의 엔드포인트 오버라이드가 `@Value("${spring.cloud.aws.url}")`를 참조하고
있었는데, 어느 yaml에도 `spring.cloud.aws.url`이라는 키는 존재한 적이 없다(있는 건 `spring.cloud.aws.s3.endpoint`).
즉 이 프로퍼티는 애플리케이션 기동 시점에 해석 불가능한 플레이스홀더였다 — 이번에
`spring.cloud.aws.s3.endpoint`를 참조하도록 고쳐서 실제로 R2 엔드포인트가 presign 서명에 반영되게 했다.

---

## 4. 설정/YAML에서 제거·변경된 값

### 4-1. `build.gradle`

원래도 이미 주석 처리돼 있던 줄(마이그레이션 흔적) — 그대로 유지, 추가로 지운 건 없음:
```groovy
//implementation 'io.awspring.cloud:spring-cloud-aws-starter-sqs'
```

### 4-2. `application-dev.yaml` (컨테이너 배포 시 활성 프로필로 추정)

**Before**
```yaml
spring:
  cloud:
    aws:
      credential:
        access-key: ${S3_ACCESS_KEY}
        secret-key: ${S3_SECRET_KEY}
      s3:
        endpoint: http://192.168.35.69:9000 #http://localhost:9000
        bucket: ${BUCKET_NAME}
        personal-base-img: ""
        project-base-img: ""
      #sqs:
       # s3-upload-queue: ${S3_UPLOAD_QUEUE_NAME}
      region: auto
        #static: ap-northeast-2
        #stack:
         # auto: false
```

**After**
```yaml
spring:
  cloud:
    aws:
      credential:
        access-key: ${S3_ACCESS_KEY}
        secret-key: ${S3_SECRET_KEY}
      s3:
        endpoint: ${S3_ENDPOINT_URL} # R2 S3 호환 엔드포인트, 예) https://<accountid>.r2.cloudflarestorage.com
        bucket: ${BUCKET_NAME}
        personal-base-img: ""
        project-base-img: ""
      region: auto

cloudflare:
  r2:
    webhook-secret: ${R2_WEBHOOK_SECRET}
```

### 4-3. `application-test.yaml` (로컬 gradle test 프로필)

**Before**
```yaml
spring:
  application:
    name: project
  autoconfigure:
    exclude:
      # awspring DefaultListenerContainerRegistry 가 start() 시 getQueueUrl(null)→NPE 를 유발.
      # auto-startup: false 는 해당 버그(3.3.0)를 우회하지 못하므로 SqsAutoConfiguration 자체를 제외.
      # batchSqsFactory 빈은 그대로 유지되고, @MockBean SqsAsyncClient 가 주입됨.
      - io.awspring.cloud.autoconfigure.sqs.SqsAutoConfiguration
  ...
  cloud:
    aws:
      ...
      s3:
        endpoint: http://192.168.35.69:9000
        bucket: multicketbucket-676928793930-ap-northeast-2-an
        ...
      sqs:
        s3-upload-queue: multicketsqs
      region:
        static: "ap-northeast-2"
        stack:
          auto: false
```

**After** — `autoconfigure.exclude` 블록(SqsAutoConfiguration 우회 핫픽스) 전체 삭제, `sqs:` 블록 삭제,
`cloudflare.r2.webhook-secret: test-r2-webhook-secret` 추가. `s3.endpoint`는 로컬 MinIO 그대로 유지
(S3 호환 API라 R2 코드 경로 테스트에도 그대로 쓸 수 있음).

> 이 `exclude` 핫픽스가 왜 있었는지: `spring-cloud-aws-starter-sqs`가 붙어있던 시절, 테스트 컨텍스트
> 로딩 시 `DefaultListenerContainerRegistry.start()`가 `getQueueUrl(null)`을 호출해 NPE가 나는 버그가
> 있었고, `auto-startup: false`로도 못 막아서 `SqsAutoConfiguration` 자체를 스프링 부트 자동설정에서
> 빼버리는 우회책을 썼었다. SQS를 아예 걷어낸 지금은 이 문제 자체가 사라졌다.

### 4-4. `docker-compose.yml`

**Before**
```yaml
      S3_ACCESS_KEY: ${S3_ACCESS_KEY}
      S3_SECRET_KEY: ${S3_SECRET_KEY}
      CDN_URL: ${CDN_URL}
      BUCKET_NAME: ${BUCKET_NAME}
      S3_UPLOAD_QUEUE_NAME: ${S3_UPLOAD_QUEUE_NAME}
```

**After**
```yaml
      S3_ACCESS_KEY: ${S3_ACCESS_KEY}
      S3_SECRET_KEY: ${S3_SECRET_KEY}
      S3_ENDPOINT_URL: ${S3_ENDPOINT_URL} # R2 S3 호환 엔드포인트, 예) https://<accountid>.r2.cloudflarestorage.com
      CDN_URL: ${CDN_URL}
      BUCKET_NAME: ${BUCKET_NAME}
      R2_WEBHOOK_SECRET: ${R2_WEBHOOK_SECRET} # TODO: 웹훅 요청 검증 미적용 상태라 현재 코드에서는 안 쓰임. 검증 추가 시 사용 예정
```

`S3_UPLOAD_QUEUE_NAME`은 더 이상 어느 코드에서도 참조하지 않아서 제거했다.

---

## 5. 테스트 코드에서 정리된 부분

`S3EventListener`의 `batchSqsFactory` 빈이 사라지면서, 그 빈의 생성자 파라미터(`SqsAsyncClient`)를
채워주기 위해 존재하던 `@MockBean SqsAsyncClient`가 3개 통합 테스트에서 더 이상 필요 없어졌다(빈 자체가
스프링 컨텍스트에 없으니 목(mock)으로 대체할 대상도 없음). import와 필드 선언을 제거했다.

- `src/test/java/com/yeogong/demo/performance/service/PerformanceRegisterIntegrationTest.java`
- `src/test/java/com/yeogong/demo/performance/service/PerformanceDeleteRollbackTest.java`
- `src/test/java/com/yeogong/demo/performance/repository/AdvancePerformanceRepositoryFilterTest.java`

각 파일에서 지운 두 줄(형태는 동일):
```java
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
...
@MockBean private SqsAsyncClient sqsAsyncClient;
```

---

## 6. 새 흐름 요약 (참고용, 상세는 `docs/S3_UPLOAD_FLOW_DEV.md` 갱신 필요)

> ⚠️ **TODO — 요청 검증 미적용 상태**: 처음엔 `X-Webhook-Secret` 헤더를 `MessageDigest.isEqual`로
> 상수시간 비교해서 불일치 시 401을 반환하는 검증을 넣었었는데, 지금 당장은 필요 없다고 판단해 빼고
> `R2WebhookController`에 TODO 주석만 남겨뒀다(`cloudflare.r2.webhook-secret` 설정값 자체는 dev/test
> yaml과 docker-compose에 그대로 남아있지만 코드에서 읽지 않는다). **즉 지금은 누구나 이 엔드포인트를
> 호출해서 `s3_file.is_updated`를 조작할 수 있는 상태다.** 실서비스 적용 전에는 반드시 인증을 다시
> 붙여야 한다 — 예전 구현은 위 "이전 구현(참고용)" 주석 및 이 문서 커밋 히스토리에서 다시 찾을 수 있다.

```
클라이언트 ─PUT(실제 파일)─▶ R2 버킷
R2 버킷 ─이벤트 알림─▶ Cloudflare Queue ─(컨슈머 Worker)─▶
  Worker가 event_data를 평탄화해서 POST /webhooks/r2/object-event 호출
    { action, bucket, key, size, eTag, eventTime, eventId }
        │
        ▼
R2WebhookController
  1) (TODO: 요청 검증 자리 — 현재 미적용)
  2) action ∈ {PutObject, CopyObject, CompleteMultipartUpload} 아니면 무시(200)
  3) key 없으면 무시(200)
  4) key URL 디코딩 → S3Service.confirmUpload(key)
        │
        ▼
S3RepositoryAdvance.bulkMarkUpdated([key])
  UPDATE s3_file SET is_updated = true WHERE key = :key
```

> ⚠️ `docs/S3_UPLOAD_FLOW_DEV.md`의 §3, §6, §7은 여전히 SQS 기준으로 작성돼 있다. 이 문서는 "삭제된
> 옛날 코드 아카이브"일 뿐이므로, 실제 개발 참고 문서로 쓰려면 `S3_UPLOAD_FLOW_DEV.md` 쪽을 R2 웹훅
> 기준으로 다시 갱신하는 게 맞다(이번 작업 범위에는 포함하지 않았음).

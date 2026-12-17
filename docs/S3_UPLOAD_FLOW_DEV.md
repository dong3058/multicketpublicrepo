# S3(R2) 파일 업로드 흐름

> 파일 위치: `docs/S3_UPLOAD_FLOW_DEV.md`
> 관련 코드: `com.yeogong.demo.s3file.*`, `com.yeogong.demo.config.infra.S3Config`, `com.yeogong.demo.config.mq.UploadVerificationMqConfig`
> 제거된 SQS 폴링 경로(옛 구현)는 `docs/SQS_TO_R2_WEBHOOK_MIGRATION_REMOVED_CODE.md` 참고. outbox를 거치지 않는 예외 사유는 `docs/OUTBOX_CDC_FLOW_DEV.md` 참고.

## 개요

| 항목 | 값 |
|---|---|
| 실제 업로드 | presignUrl로 클라이언트가 R2에 **직접 PUT** — 파일 바이트는 서버를 거치지 않음 |
| presign 발급 2종 | v1(`POST /s3/presignurl`, multipart, 검증용 파일을 함께 받음) / v2(`POST /api/v2/s3/presignurl`, JSON, 파일 없이 체크섬·형식·크기만 신고) |
| 업로드 완료 확인 | R2 이벤트 알림 → Cloudflare Worker 웹훅(`R2WebhookController`) → outbox 없이 `r2.uploadVerification` 큐 직접 발행 → 전용 컨슈머가 파일을 내려받아 끝까지 디코딩 검증 |
| 삭제 | `s3_file.deleted=true` soft-delete만. 실제 R2 오브젝트는 지우지 않음 |
| 레거시 | `outbox.R2_OBJECT_UPLOAD`(옛 outbox 경로)는 더 이상 발행되지 않지만, `OutboxQueue` enum에 남아 있어 API 서버 컨슈머는 계속 기동된다 — 관리자 수동 재실행만 탐 |

## 1. v1 presign 발급 (`POST /s3/presignurl`, multipart/form-data)

```
POST /s3/presignurl  { file(MultipartFile), s3RefType }
        │
        ▼
S3Controller.requestPreSignUrl() → S3Service.providePresignUrl(request)
        │
        ▼
S3ImageValidator.validate(file)
  ├─ file 비어있음 / size > spring.filesize(5MB) → IllegalArgumentException, presign 미발급
  ├─ 앞 12바이트 매직바이트(JPEG FF D8 FF / PNG 89504E47.. / WEBP RIFF..WEBP) 불일치 → IllegalArgumentException
  └─ 통과 → FileType 반환 (2:3 비율 checkRatio 호출은 주석 처리돼 비활성)
        │
        ▼
key = "{folderName}/{refType}/{UUID}.{ext}"
S3FilePort.save(S3File(key, refType))   ← isUpdated=false, deleted=false로 미리 저장
        │
        ▼
FileUploadUrlIssuer.issuePutUrl(key, fileType.getMimeType(), file.getSize())
  └─ S3PresignedUrlIssuer: PutObjectRequest + S3Presigner, 유효시간 10분
        │
        ▼
PresignResponse { presignUrl, cdnUrl }
```

| 결정 | 내용 |
|---|---|
| key 선저장 | 실제 업로드 여부와 무관하게 presign 발급 시점에 `S3File` row가 먼저 생김(고아 row 정리 배치 없음, §6 참고) |
| 검증용 파일 ≠ 업로드 파일 | 서버는 검증에 쓴 파일과 클라이언트가 실제 PUT하는 파일이 같다고 가정만 함(강제 불가) |

**관련 컴포넌트**
- `S3ImageValidator.validate` — 매직바이트/용량만 보는 최소 검증, S3·DB 미접근
- `FileUploadUrlIssuer`(port) / `S3PresignedUrlIssuer`(infra) — presigned PUT URL 서명
- `S3ImageValidator.validateWithChecksum`/`ValidatedImage` — 체크섬까지 보는 더 엄격한 검증 메서드가 존재하나 현재 어떤 presign 경로도 호출하지 않음(테스트 전용)

## 2. v2 presign 발급 (`POST /api/v2/s3/presignurl`, application/json)

```
POST /api/v2/s3/presignurl  { checksumSha256(Base64 44자), fileType(MIME), contentLength, s3RefType }
        │
        ▼
S3V2Controller.requestPreSignUrl() → S3Service.providePresignUrlV2(request)
        │
        ▼
S3ImageValidator.validateDeclaredUpload(fileType, contentLength)
  ├─ contentLength ≤ 0 → IllegalArgumentException
  ├─ contentLength > spring.filesize(5MB) → IllegalArgumentException
  └─ FileType.fromMimeType(fileType) 실패(미지원 MIME) → IllegalArgumentException
        │
        ▼
key 생성 + S3FilePort.save(S3File(key, refType))   ← v1과 같은 registerKey()
        │
        ▼
FileUploadUrlIssuer.issuePutUrl(key, fileType, contentLength, checksumSha256)
  └─ S3PresignedUrlIssuer: PutObjectRequest.checksumSHA256(..) → x-amz-checksum-sha256이 서명 헤더에 포함
        │
        ▼
PresignResponseV2 { presignUrl, cdnUrl, checksumSha256(요청값 그대로 반환) }
        │
        ▼
클라이언트 PUT presignUrl (헤더: Content-Type, Content-Length, x-amz-checksum-sha256)
  └─ 신고값과 다른 바이트/헤더 누락 → R2가 업로드 거부
```

| 결정 | 내용 |
|---|---|
| 파일 미전송 | v1과 달리 서버는 파일을 전혀 받지 않음 — 실제 이미지 여부는 §4에서 비동기 확인 |
| 해상도 제한 | 이 요청·응답으로는 확인되지 않음(한 변 8000px, 전체 2400만 픽셀 — §4에서 확인) |

**관련 컴포넌트**
- `PresignRequestV2` — `checksumSha256`(`^[A-Za-z0-9+/]{43}=$`), `fileType`, `contentLength`(`@Positive`), `s3RefType`
- v1(`/s3/presignurl`)은 체크섬 없이 그대로 동작, 두 경로 병존

### `S3RefType` / `FileType`

| enum | 값 |
|---|---|
| `S3RefType` | `PERFORMANCE_POSTER`, `PERFORMANCE_DETAIL_IMAGE`, `CREW_PROFILE`, `MEMBER_PROFILE`, `BANNER_IMAGE`(key 2번째 세그먼트) |
| `FileType` | `JPEG`/`PNG`/`WEBP` → 확장자·MIME·폴더명(`img`) 매핑 |

`S3RefType.getRoutingKey()`는 정의만 있고 어디에서도 호출되지 않음(죽은 코드, 의존 금지).

## 3. 업로드 완료 웹훅 (`POST /webhooks/r2/object-event`)

```
Cloudflare Worker → POST /webhooks/r2/object-event
  헤더: X-Webhook-Timestamp(Unix 초), X-Webhook-Signature(hex)
  본문(rawBody 원본 그대로 수신): { action, bucket, key, size, eTag, eventTime, eventId }
        │
        ▼
R2WebhookSignatureVerifier.verify(timestamp, signature, rawBody)
  ├─ |현재 epoch초 − timestamp| > 300 → false
  ├─ expected = HMAC-SHA256(cloudflare.r2.webhook-secret, timestamp + "." + rawBody)
  └─ MessageDigest.isEqual(expected, hex 디코딩한 signature)   ← 상수시간 비교
  헤더 누락/형식 오류/불일치 → 401, 이후 처리 없음
        │
        ▼  (검증 통과 뒤에만 파싱)
ObjectMapper.readValue(rawBody, R2WebhookEventDto)  실패 → 400
        │
        ▼
action ∉ {PutObject, CopyObject, CompleteMultipartUpload} → 200 무시(로그만)
key 없음/blank → 200 무시
        │
        ▼
key = URLDecoder.decode(event.getKey())   ← 실패 시 원본 그대로(warn 로그)
        │
        ▼
R2UploadVerificationPublisher.publish(R2ObjectUploadEvent(key, eventId))
  └─ rabbitTemplate.convertAndSend("", "r2.uploadVerification", event)  ← outbox 미경유
  └─ publisher confirm(최대 5초) 대기 — ack 못 받음/미라우팅 → 예외 → 500(Worker 재전송)
        │
        ▼
200 OK
```

| 결정 | 내용 |
|---|---|
| outbox 미경유 사유 | 함께 커밋할 DB 변경이 없는 웹훅이라 원자성 보장 불필요(`OUTBOX_CDC_FLOW_DEV.md`) — publisher confirm으로 유실만 막음 |
| 재전송 안전성 | 같은 key를 다시 검증해도 같은 결과를 같은 값으로 쓰므로 inbox 수준 처리권 불필요 |

**관련 컴포넌트**
- `R2WebhookSignatureVerifier` — 타임스탬프 ±5분 + HMAC-SHA256 상수시간 비교
- `R2UploadVerificationPublisher` — outbox 없이 큐 직접 발행, confirm까지 동기 대기
- `R2WebhookEventDto` — Worker가 평탄화해 보내는 payload(`action`/`bucket`/`key`/`size`/`eTag`/`eventTime`/`eventId`)

## 4. 업로드 검증 큐 소비 (`r2.uploadVerification`, 전용 컨슈머)

```
r2.uploadVerification 큐 수신 (quorum, prefetch 1·동시성 1, UploadVerificationMqConfig)
        │
        ▼
R2UploadVerificationListener.onMessage(message)
  메시지 해석 실패 / key 없음 → AmqpRejectAndDontRequeueException (requeue 없이 폐기)
        │
        ▼
S3Client.getObject(bucket, key)   ← R2에서 동기 다운로드, 트랜잭션 없음
  ├─ NoSuchKeyException → 로그만 남기고 종료(웹훅 뒤 이미 지워진 오브젝트, 재시도 안 함)
  └─ IOException(스트림 close 실패 등) → UncheckedIOException → quorum 재시도(최대 2회)
        │
        ▼
S3UploadVerificationService.verify(key, content)
  └─ S3ImageValidator.validateStoredImage(content)  ← 매직바이트+전체 디코딩(해상도 ≤8000px·≤2400만픽셀)+SHA-256
        ├─ 통과 → S3FilePort.markVerified(key)
        │    UPDATE s3_file SET is_updated=true, verification_failed=false, verification_failure_reason=NULL WHERE key=?
        └─ IllegalArgumentException(이미지 아님/해상도 초과) → S3FilePort.markVerificationFailed(key, reason)
             UPDATE s3_file SET is_updated=false, verification_failed=true, verification_failure_reason=? WHERE key=?
        │
        ▼ (재시도 2회 소진 시)
AmqpRejectAndDontRequeueException — 로그만 남기고 폐기, 해당 파일은 미확인 상태로 남음
```

| 결정 | 내용 |
|---|---|
| prefetch 1·동시성 1 | 이미지 전체 디코딩이 API 서버와 같은 JVM 힙·CPU를 쓰므로 한 번에 한 파일만 순서대로 처리 |
| DLX 없음 | outbox/inbox 행이 없는 큐라 `RabbitMqManager` DLQ 경로를 타지 않음 — quorum 큐 전달 한도 소진 시 그냥 버림 |
| s3_file 행 없음 | presign 없이 버킷에 직접 올라간 오브젝트 등 — `markVerified` 0건 갱신이면 warn 로그만 남기고 통과 처리 |

**관련 컴포넌트**
- `UploadVerificationMqConfig`(infra) — 큐 선언(quorum, deliveryLimit) + 전용 컨테이너(prefetch 1·동시성 1·재시도 2회) 기동
- `R2UploadVerificationListener`(infra) — 큐 수신 → R2 다운로드 → 검증 호출
- `S3UploadVerificationService`(domain) — 검증 결과를 `s3_file`에 기록, 트랜잭션은 UPDATE 한 문장에만
- `S3Config#s3Client`(infra) — 컨슈머가 R2에서 내려받는 동기 `S3Client` 빈(path-style)

## 5. 파일 삭제

```
DELETE /s3 { cdnUrl }                              도메인 서비스 내부 호출(예: PerformanceUpdateService)
        │                                           S3Service.bulkDeleteByCdnUrls(List<cdnUrl>)
        ▼                                                   │
S3Controller.requestDelete()                                ▼
        │                                           각 cdnUrl → extractKeyFromCdnUrl()
        ▼                                             CDN 도메인 불일치(KOPIS 외부 포스터 등) → null → 제외
S3Service.deleteS3File(cdnUrl)                               │
        │                                                    ▼
extractKeyFromCdnUrl(cdnUrl)                        S3RepositoryAdvance.bulkS3FIleDeleteByKeys(keys)
  prefix 불일치 → null, 이후 아무 것도 안 함              UPDATE s3_file SET deleted=true WHERE key IN (:keys)
        │
        ▼
S3FilePort.findByKey(key) 없음 → 아무 것도 안 함
        │
        ▼
S3File.markDeleted() → deleted를 항상 true로 SET(멱등)
```

| 결정 | 내용 |
|---|---|
| soft-delete만 | 실제 R2 오브젝트를 지우는 코드 없음 — 물리 삭제는 이 서비스 범위 밖(별도 라이프사이클 정책 추정) |
| 멱등 | 단건(`markDeleted`)·벌크(QueryDSL UPDATE) 모두 항상 `true`로 SET, 여러 번 호출해도 결과 동일 |

**관련 컴포넌트**
- `S3Service.bulkDeleteByCdnUrls` — 다른 도메인이 자신의 삭제 로직 안에서 호출하는 내부 메서드

## 6. 레거시 — outbox `R2_OBJECT_UPLOAD` 경로 (관리자 수동 재실행만)

```
PATCH /admin/failed-event/{id}/retry   (InboxEventService.retry, 지원 타입 목록에 R2_OBJECT_UPLOAD 포함)
        │
        ▼
RabbitMqManager.processByType, case R2_OBJECT_UPLOAD
        │
        ▼
S3Service.confirmUploads(keys)
  UPDATE s3_file SET is_updated=true WHERE key IN (:keys)   ← 파일 내용 검증 없음(이미지인지 확인 안 함)
```

| 결정 | 내용 |
|---|---|
| 더 이상 발행 안 함 | 웹훅이 §3으로 바뀐 뒤 `R2_OBJECT_UPLOAD` outbox 이벤트를 새로 쌓는 코드는 없음 — 전환 전 적재분·FAILED inbox 행의 관리자 재실행만 이 경로를 탐 |
| 컨슈머는 계속 기동 | `OutboxQueue` enum이 모든 `OutboxEventType`에 큐 배정을 강제해, `outbox.R2_OBJECT_UPLOAD` 큐 컨테이너도 다른 outbox 큐와 함께 계속 뜸(`RabbitMqManager.outboxEventSetting`이 `OutboxQueue.values()` 전체를 순회) |

## `S3KeyUpdatedEvent` — 죽은 코드

`domain/S3KeyUpdatedEvent.java`에 `key/url/refId/refType`를 담는 이벤트 클래스가 정의돼 있으나, 발행(publish)·구독(listen)하는 코드가 전혀 없음. `R2ObjectUploadEvent`(§3·§4에서 실제 쓰이는 MQ 이벤트)와 이름이 비슷해 혼동하기 쉬우니 참고만 하고 의존하지 말 것.

## 데이터 모델 — `s3_file`

| 컬럼 | 설명 |
|---|---|
| `id` | PK, identity |
| `ref_type` | `S3RefType` |
| `key` | unique, `{folder}/{refType}/{uuid}.{ext}` |
| `is_updated` | presign 발급 시 false → §4에서 검증 통과 시 true |
| `deleted` | soft-delete 플래그(§5, 멱등) |
| `verification_failed` | §4에서 이미지가 아니거나 해상도·용량 제한 초과로 거부됐으면 true(changelog 125) |
| `verification_failure_reason` | 위 실패 사유 메시지 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `s3file/controller/S3Controller.java`(app) | `/s3/presignurl`(POST, multipart, §1), `/s3`(DELETE, §5) |
| `s3file/controller/S3V2Controller.java`(app) | `/api/v2/s3/presignurl`(POST, JSON, §2) |
| `s3file/controller/R2WebhookController.java`(app) | `/webhooks/r2/object-event` — 서명 검증 후 업로드 검증 큐 발행(§3) |
| `s3file/controller/R2WebhookSignatureVerifier.java`(app) | 웹훅 HMAC-SHA256 서명·타임스탬프(±5분) 검증(§3) |
| `s3file/service/S3Service.java`(domain) | presign 발급(v1/v2), key↔cdnUrl 변환, 삭제, `confirmUploads`(§6) |
| `s3file/service/S3ImageValidator.java`(domain) | v1 매직바이트 검증(`validate`), v2 신고값 검증(`validateDeclaredUpload`), 스토리지 전체 디코딩 검증(`validateStoredImage`) |
| `s3file/service/S3UploadVerificationService.java`(domain) | 검증 결과를 `s3_file`에 기록(§4) |
| `s3file/port/FileUploadUrlIssuer.java`(domain) / `s3file/service/S3PresignedUrlIssuer.java`(infra) | presigned PUT URL 서명 포트·구현 |
| `s3file/port/S3FilePort.java`(domain) / `s3file/adapter/S3FilePersistenceAdapter.java`(domain) | 저장소 out port·구현 |
| `s3file/repository/S3Repo.java`, `S3RepositoryAdvance.java`(domain) | 단건 조회(JPA), 벌크/검증 결과 갱신(QueryDSL) |
| `s3file/domain/entitiy/S3File.java`(domain) | 엔티티 — `isUpdated`/`deleted`/`verificationFailed`/`verificationFailureReason` |
| `s3file/domain/S3RefType.java`, `domain/FileType.java`(domain) | 업로드 대상/파일 형식 enum |
| `s3file/domain/S3KeyUpdatedEvent.java`(domain) | 죽은 코드(발행·구독 없음) |
| `s3file/event/R2ObjectUploadEvent.java`(domain) | 업로드 검증 큐 payload(`key`, `eventId`) |
| `s3file/dto/*.java`(domain) | `PresignRequest`/`V2`, `PresignResponse`/`V2`, `ValidatedImage`, `RequestDelete`, `R2WebhookEventDto` |
| `s3file/service/R2UploadVerificationPublisher.java`(infra) | 웹훅이 outbox 없이 업로드 검증 큐로 직접 발행(§3) |
| `s3file/listener/R2UploadVerificationListener.java`(infra) | 큐 소비 → R2 다운로드 → 검증 호출(§4) |
| `config/mq/UploadVerificationMqConfig.java`(infra) | `r2.uploadVerification` quorum 큐 + 전용 컨슈머 컨테이너(§4) |
| `config/mq/MqConstants.java#UPLOAD_VERIFICATION_QUEUE`(infra) | 큐 이름 상수(`r2.uploadVerification`) |
| `config/mq/OutboxQueue.java#R2_OBJECT_UPLOAD`(infra) | 레거시 outbox 큐 배정(§6) — 더 이상 발행되지 않지만 컨슈머는 계속 뜸 |
| `config/mq/RabbitMqManager.java#processByType`(`case R2_OBJECT_UPLOAD`)(infra) | 관리자 재실행 전용 소비 로직(§6) |
| `config/infra/S3Config.java`(infra) | `S3Presigner` 빈 + 업로드 검증 큐 소비자가 쓰는 동기 `S3Client` 빈(path-style) |
| `admin/AdminController.java`(app) | `PATCH /admin/failed-event/{id}/retry` — `R2_OBJECT_UPLOAD` 포함 재실행 엔드포인트(§6) |
| `db/changelog/changes/125-add-s3-file-verification.sql` | `s3_file.verification_failed`/`verification_failure_reason` 컬럼 추가 |

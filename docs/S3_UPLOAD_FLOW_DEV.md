# S3 파일 업로드 흐름 (개발자용)

> 파일 위치: `docs/S3_UPLOAD_FLOW_DEV.md`
> 관련 코드: `com.yeogong.demo.s3file.*`, `com.yeogong.demo.config.S3Config`

---

## 1. 개요

이 프로젝트는 실제 파일 바이트는 서버를 거치지 않고 **Presigned URL로 클라이언트가 S3에 직접 업로드**하는
방식을 쓴다. v1은 presign 발급 시 클라이언트가 이미지 파일을 함께 보내야 하며, 서버는 그 파일을
**오직 검증(매직바이트/5MB 용량) 목적으로만** 잠깐 받아서 열어본다(§2). v2는 파일을 전혀 보내지
않고 클라이언트가 미리 계산한 체크섬·형식·크기만 보낸다(§2-2). 어느 쪽도 서버가 실제로 S3에
대신 업로드하지는 않는다.

```
클라이언트 ──①POST /s3/presignurl (v1, multipart: file, s3RefType)──▶ 서버
클라이언트 ──①POST /api/v2/s3/presignurl (v2, JSON: checksumSha256/fileType/contentLength/s3RefType)──▶ 서버
                                                                    └─ S3File row 미리 저장 + presign 발급 (§2, §2-2)
클라이언트 ◀──presignUrl, cdnUrl───────────────────────────────── 서버
클라이언트 ──②PUT (실제 파일 바이트)─────────────────────▶ R2 버킷   ← 이 단계는 서버를 거치지 않음
R2 버킷    ──③이벤트 알림──▶ Cloudflare Queue ──(컨슈머 Worker)──▶ POST /webhooks/r2/object-event
                                                                   ├─ R2WebhookController: HMAC-SHA256 서명 검증
                                                                   └─ 통과 시 업로드 검증 큐(r2.uploadVerification)에 바로 적재
                                                                        (outbox 거치지 않음 — 예외 사유는 `docs/OUTBOX_CDC_FLOW_DEV.md` 참고)
                                                                        └─④ R2UploadVerificationListener(전용 컨슈머, prefetch 1·동시성 1)
                                                                           가 key로 R2에서 파일을 내려받아 끝까지
                                                                           디코딩해 검증 (§3-1)
클라이언트 ──⑤cdnUrl을 도메인 API에 전달 (공연/회원 등록·수정)
```

핵심 설계 포인트:
- 서버는 **presign 발급 시점에 S3 key를 먼저 DB에 기록**한다(`S3File`, `isUpdated=false`).
- v1은 검증용 사본 파일을 함께 받아 매직바이트만 확인하고, v2는 파일을 전혀 받지 않고 클라이언트가
  미리 계산한 체크섬·MIME·크기만 받아 그대로 서명에 넣는다(§2-2). 어느 쪽도 실제 파일 바이트는
  이 서버를 거치지 않는다 — 업로드(②)는 항상 클라이언트가 presignUrl로 R2에 직접 PUT한다.
- 업로드가 끝난 뒤 실제로 이미지가 맞는지(위장·손상, 해상도 제한)는 **R2 이벤트 웹훅이 바로 적재하는
  업로드 검증 큐(`r2.uploadVerification`)를 API 서버 안의 전용 컨슈머(prefetch 1·동시성 1)가
  순서대로 비동기로 확인**한다(§3-1). 예전엔 S3 이벤트 알림을 SQS 큐로 직접 받았다(배경은
  `docs/SQS_TO_R2_WEBHOOK_MIGRATION_REMOVED_CODE.md`). 이 큐는 outbox를 거치지 않는 예외다 —
  이유는 [`OUTBOX_CDC_FLOW_DEV.md`](OUTBOX_CDC_FLOW_DEV.md) 참고.
- 파일 삭제는 실제 S3(R2) 오브젝트를 지우는 게 아니라 **`s3_file.deleted` 플래그를 세우는 soft-delete**다(§4).

---

## 2. Presigned URL 발급 (`POST /s3/presignurl`, multipart/form-data)

`S3Controller.requestPreSignUrl()` → `S3Service.providePresignUrl()`

```
PresignRequest { file(MultipartFile), s3RefType }   ← multipart/form-data, JSON 아님
        │
        ▼
S3ImageValidator.validate(file)                     ← §2-1
  └─ 실패 → RuntimeException, presign 발급하지 않고 즉시 반환
        │  (반환값: 매직바이트로 판별된 실제 FileType)
        ▼
key 생성: "{folderName}/{refType}/{UUID}.{ext}"
  예) img/performance_poster/3f2a-....jpg
cdn  생성: "https://{spring.cdnurl}/{key}"
        │
        ▼
S3File(key, refType) DB 저장   ← 이 시점엔 실제 업로드 여부와 무관하게 row가 먼저 생김 (isUpdated=false, deleted=false)
        │
        ▼
S3Presigner.presignPutObject(bucket, key, fileType.getMimeType(), file.getSize(), 유효시간 10분)
        │
        ▼
PresignResponse { presignUrl, cdnUrl } 반환
```

**관련 컴포넌트**
- `S3ImageValidator` — 매직바이트/비율/용량만 확인하는 최소 자원 검증기, S3나 DB에 손대지 않음(§2-1)
- `S3Presigner` — `S3Config`가 만드는 빈, presigned PUT URL 서명을 담당
- `S3File` — presign 발급 시점에 미리 저장되는 엔티티(`isUpdated=false`로 시작, §3-1에서 업로드 검증 큐 소비자가 검증 통과 시 true로 갱신)

- `S3Presigner` 빈은 `S3Config`에서 access/secret key + region으로 생성(`StaticCredentialsProvider`).
- 클라이언트는 검증에 쓴 것과 **같은 파일**을 `presignUrl`로 **직접 S3에 PUT**하고, 이후 도메인 API(공연
  등록/수정, 회원 프로필 등)에는 `cdnUrl`만 넘긴다. 검증 시점과 실제 PUT 시점 사이에 클라이언트가 다른
  파일을 보내는 것까지는 서버가 막지 않는다(신뢰 경계는 "같은 요청 흐름 안에서 클라이언트가 같은 파일을
  쓴다"는 것까지).
- `contentType`/`fileSize`는 더 이상 클라이언트 자기신고 필드가 아니다 — `fileType`은 매직바이트 판별
  결과, `contentLength`는 실제로 서버가 받은 `file.getSize()`를 그대로 쓴다.

### 2-1. `S3ImageValidator` — 최소 자원 검증

`s3file/S3ImageValidator.java`. S3나 DB에 손대지 않는 순수 검증 컴포넌트. 파일 전체를 메모리에 올리지
않고 필요한 부분만 읽는다.

```
validate(MultipartFile file) → FileType
  1) file.isEmpty() → RuntimeException("파일이 비어 있습니다")
  2) file.getSize() > spring.filesize(기본 5MB) → RuntimeException("파일이 사이즈가 너무 큽니다")
  3) 앞 12바이트만 읽어 매직바이트 판별
       JPEG: FF D8 FF
       PNG : 89 50 4E 47 0D 0A 1A 0A
       WEBP: offset0 "RIFF", offset8 "WEBP"
     불일치 → RuntimeException("지원하지 않는 파일 형식입니다")
  4) [비활성] checkRatio(file) — 2:3 비율 검증은 호출부를 주석 처리해 현재 실행되지 않음
       ImageIO.createImageInputStream(file.getInputStream()) → getImageReaders → reader.getWidth/getHeight
       |ratio - 2/3| / (2/3) > 0.02 → RuntimeException("이미지 비율이 2:3이 아닙니다 (width=.., height=..)")
  5) 통과 시 매직바이트로 판별된 FileType 반환
```

- WEBP는 JDK `javax.imageio`에 내장 리더가 없어 `com.twelvemonkeys.imageio:imageio-webp` 의존성을 추가해
  ImageIO SPI로 등록했다(`ImageIO.scanForPlugins()`를 정적 초기화 블록에서 한 번 호출 — Spring Boot fat
  jar에서 `ServiceLoader` 자동탐색이 누락되는 경우에 대한 안전장치). JPEG/PNG는 JDK 내장 리더 그대로 사용.
- `ImageReader.getWidth(0)`/`getHeight(0)`은 스펙상 헤더만 읽고 래스터(픽셀) 디코딩은 하지 않으므로,
  대용량 이미지라도 실제 픽셀 데이터를 메모리에 올리지 않는다.
- `MultipartFile.getInputStream()`을 매직바이트 판별 → 비율 검증 두 번 호출하는데, Spring Boot 기본
  멀티파트 설정(`file-size-threshold: 0`)에서 업로드된 파일은 즉시 디스크에 스풀되므로 여러 번 새로 열어도
  안전하다(메모리 상 스트림을 mark/reset 할 필요 없음).
- 2:3 비율 허용오차(±2%)와 "선언된 타입은 아예 받지 않는다"는 설계는 프로젝트 컨벤션 확인 없이 합리적
  기본값으로 정한 것이므로, 실제 포스터 이미지 파이프라인(리사이징/크롭 정책)과 맞지 않으면 조정이
  필요할 수 있다.

### 2-2. v2 — 파일 없는 선언 기반 presign (`POST /api/v2/s3/presignurl`, application/json)

`S3V2Controller.requestPreSignUrl()` → `S3Service.providePresignUrlV2()`. 파일을 전혀 받지 않고,
클라이언트가 미리 계산한 체크섬·형식·크기를 그대로 서명에 넣는다 — 실제 이미지인지는 업로드가 끝난
뒤 업로드 검증 큐 소비자가 비동기로 확인한다(§3-1).

```
PresignRequestV2 { checksumSha256(Base64 44자, SHA-256), fileType(MIME), contentLength(바이트), s3RefType }
        │
        ▼
S3ImageValidator.validateDeclaredUpload(fileType, contentLength)
  ├─ contentLength ≤ 0 → IllegalArgumentException("파일이 비어 있습니다")
  ├─ contentLength > 5MB → IllegalArgumentException("파일이 사이즈가 너무 큽니다")
  └─ FileType.fromMimeType(fileType)  ← image/jpeg·image/png·image/webp 외 → 예외
        │
        ▼
key 생성 + S3File(key, refType) DB 저장   ← v1과 같은 registerKey()
        │
        ▼
FileUploadUrlIssuer.issuePutUrl(key, mime, contentLength, checksumSha256)
  └─ S3PresignedUrlIssuer: PutObjectRequest.checksumSHA256(..) → x-amz-checksum-sha256이 서명 헤더에 포함
        │
        ▼
PresignResponseV2 { presignUrl, cdnUrl, checksumSha256(요청값을 그대로 반환) } 반환
        │
        ▼
클라이언트 PUT presignUrl  (헤더: Content-Type={fileType}, Content-Length={contentLength}, x-amz-checksum-sha256={checksumSha256})
  └─ 신고한 값과 다른 바이트/헤더 누락 → R2가 업로드 거부
```

업로드가 끝난 뒤 실제로 이미지가 맞는지, 해상도(한 변 8000px 또는 전체 2400만 픽셀) 제한을 넘지
않는지는 이 요청·응답으로는 확인되지 않는다 — 위반해도 presign·PUT은 그대로 성공하고, 뒤이어
업로드 검증 큐 소비자가 §3-1에서 실패로 기록한다.

**관련 컴포넌트**
- `S3V2Controller` — `/api/v2/s3/presignurl` (JSON), `ApiVersionPathConfig`의 v1 prefix 대상에서 제외됨
- `PresignRequestV2` — `checksumSha256`(Base64 44자 패턴 검증)·`fileType`·`contentLength`(양수, `@Positive`)·`s3RefType`
- `S3ImageValidator.validateDeclaredUpload` — 파일 없이 신고된 크기·형식만 확인(0 이하/5MB 초과, 미지원 MIME)
- `PresignResponseV2` — v1 응답 + `checksumSha256`(요청값 그대로 반환)
- v1(`POST /api/v1/s3/presignurl`)은 체크섬 없이 그대로 동작한다

### `S3RefType` / `FileType`

| enum | 용도 |
|---|---|
| `S3RefType` (`PERFORMANCE_POSTER`, `PERFORMANCE_DETAIL_IMAGE`, `CREW_PROFILE`, `MEMBER_PROFILE`, `BANNER_IMAGE`) | key 경로의 2번째 세그먼트, `S3File.refType` 컬럼. `BANNER_IMAGE`도 다른 refType과 동일하게 이 엔드포인트로 presign을 받아 그 결과 CDN URL을 `Banner.imageUrl`에 그대로 저장한다 |
| `FileType` (`JPEG`, `PNG`, `WEBP`) | MIME → 확장자/폴더명(`img`) 매핑 |

> `S3RefType.getRoutingKey()`는 정의만 되어 있고 코드 어디에서도 호출되지 않는다(RabbitMQ 라우팅에 쓰려던 흔적으로 보이나 미사용). 이 필드에 의존해서 새 기능을 만들지 말 것.

---

## 3. 업로드 완료 확인 (R2 이벤트 → Worker 웹훅 → 업로드 검증 큐 → 검증)

서버는 클라이언트의 PUT 성공 여부를 알 방법이 없으므로, **R2 버킷 이벤트 알림을 중계하는 Cloudflare
Worker의 웹훅**으로 비동기 확인한다. 예전엔 S3 이벤트 알림을 SQS 큐로 직접 받아 `S3EventListener`가
폴링했지만, 그 클래스는 삭제됐고 지금은 웹훅 1건을 받아 업로드 검증 큐(`r2.uploadVerification`)에
바로 적재한 뒤(`docs/SQS_TO_R2_WEBHOOK_MIGRATION_REMOVED_CODE.md`에 삭제된 옛 구현이 아카이브돼
있음), 그 큐를 전용 컨슈머가 받아 실제 파일을 검증하는 구조다(§3-1). 이 큐는 outbox를 거치지
않는다 — 함께 커밋할 DB 변경이 없는 웹훅 발행이라 outbox의 원자성 보장이 필요 없기 때문이며,
자세한 사유는 [`OUTBOX_CDC_FLOW_DEV.md`](OUTBOX_CDC_FLOW_DEV.md)의 "outbox를 거치지 않는 예외" 참고.

`R2WebhookController.handleObjectEvent()` (`POST /webhooks/r2/object-event`)

```
Worker → POST /webhooks/r2/object-event
  헤더: X-Webhook-Timestamp(Unix 초), X-Webhook-Signature(hex)
  본문: { action, bucket, key, size, eTag, eventTime, eventId }   ← @RequestBody String rawBody로 원본 그대로 받음
        │
        ▼
R2WebhookSignatureVerifier.verify(timestamp, signature, rawBody)
  ├─ ① |현재 epoch 초 − timestamp| > 300 → false
  ├─ ② expected = HMAC-SHA256(cloudflare.r2.webhook-secret, timestamp + "." + rawBody)
  └─ ③ MessageDigest.isEqual(expected, hex 디코딩한 signature)
  └─ 헤더 누락 / 숫자·hex 형식 오류 / 불일치 → 401 반환, 이후 아무 것도 안 함
        │
        ▼
ObjectMapper.readValue(rawBody, R2WebhookEventDto)   ← 검증 통과 뒤에만 파싱
  └─ JSON 아님 → 400
        │
        ▼
action ∉ {PutObject, CopyObject, CompleteMultipartUpload} → 200으로 무시(로그만 남김)
key 없음/blank → 200으로 무시
        │
        ▼
key = URLDecoder.decode(event.getKey())   ← 디코딩 실패 시 원본 key 그대로 사용(warn 로그)
        │
        ▼
R2UploadVerificationPublisher.publish(R2ObjectUploadEvent(key, eventId))
  └─ rabbitTemplate.convertAndSend("", "r2.uploadVerification", event)  ← outbox 거치지 않고 큐에 바로 적재
  └─ publisher confirm(최대 5초) 대기 — ack 못 받거나 라우팅 실패 시 예외 → 500 (웹훅이 재전송)
        │
        ▼ (확인 성공 시 웹훅 응답 200, §3-1 참고)
```

**관련 컴포넌트**
- `R2WebhookSignatureVerifier` — 타임스탬프 ±5분 확인 + HMAC-SHA256 서명 상수시간 비교
- `R2WebhookController` — Worker의 R2 오브젝트 이벤트 웹훅 수신, 서명 검증·파싱·액션 필터링 후
  `R2UploadVerificationPublisher.publish`까지만 동기 처리
- `R2UploadVerificationPublisher` — outbox 없이 업로드 검증 큐에 직접 발행, 브로커 confirm까지 대기
- `R2ObjectUploadEvent` — 큐에 그대로 실리는 페이로드(`key`, `eventId`)

웹훅 요청 자체는 동기 처리(시크릿 검증 → 조건 필터링 → 큐 적재 확인)뿐이고, 실제 파일 검증·`isUpdated`
갱신은 §3-1의 전용 컨슈머가 비동기로 수행한다 — 웹훅 호출 1건이 곧바로 DB를 갱신하지 않는다. 이 큐는
outbox/inbox 중복제거·재시도 메커니즘을 쓰지 않는다 — 같은 key를 다시 검증해도 같은 결과를 같은 값으로
쓰므로 재전달 자체가 안전해 inbox 수준의 처리권 보장이 필요 없기 때문이다. 큐 자체의 재시도(2회)와
폐기 정책은 §3-1 참고.

### 3-1. 업로드 검증 큐 소비자 — 업로드 파일 검증 (`r2.uploadVerification` 큐, 전용 컨슈머)

`R2UploadVerificationListener.onMessage()`(`infra`). API 서버와 같은 프로세스에서 돌지만
`UploadVerificationMqConfig`가 prefetch 1·동시성 1(늘리지 않음)의 전용 컨테이너로 띄워, 이미지
디코딩이 API 요청 처리 스레드·힙을 잠식하지 않고 한 번에 한 파일씩 순서대로 처리되게 한다. 이 큐는
outbox를 거치지 않으므로 `inbox_event` 처리권·DLX도 쓰지 않는다 — quorum 큐 자체의 전달 한도(2회)를
넘기면 재시도 인터셉터가 로그만 남기고 메시지를 버린다(해당 파일은 미확인 상태로 남음).

```
r2.uploadVerification 큐 수신 (payload=R2ObjectUploadEvent, JSON)
  └─ 해석 실패 / key 없음 → AmqpRejectAndDontRequeueException (requeue 없이 폐기 — DLX 없음)
        │
        ▼
S3Client.getObject(bucket, key)   ← R2에서 동기로 다운로드, 트랜잭션 없음
  ├─ NoSuchKeyException → 로그만 남기고 종료(웹훅 뒤 이미 지워진 오브젝트, 재시도 안 함)
  └─ 읽기 중 IOException → UncheckedIOException (재시도 최대 2회 → 소진 시 로그만 남기고 폐기)
        │
        ▼
S3UploadVerificationService.verify(key, content)
  └─ S3ImageValidator.validateStoredImage(content)   ← validateWithChecksum과 같은 기준(매직바이트, 해상도 제한, 전체 디코딩, SHA-256)
        ├─ 통과 → S3FilePort.markVerified(key)
        │          UPDATE s3_file SET is_updated=true, verification_failed=false, verification_failure_reason=NULL WHERE key=:key
        └─ IllegalArgumentException(이미지 아님/해상도 초과) → S3FilePort.markVerificationFailed(key, reason)
                   UPDATE s3_file SET is_updated=false, verification_failed=true, verification_failure_reason=:reason WHERE key=:key
```

**관련 컴포넌트**
- `R2UploadVerificationPublisher`(`infra`) — 웹훅이 outbox 없이 이 큐로 직접 발행, 브로커 confirm까지 동기로 대기(§3)
- `UploadVerificationMqConfig`(`infra`) — `r2.uploadVerification` quorum 큐 선언 + 전용 컨슈머 컨테이너(prefetch 1·동시성 1), 재시도 2회 소진 시 폐기
- `R2UploadVerificationListener`(`infra`) — 큐 수신 → R2 다운로드 → 검증 호출, 메시지 해석 실패는 requeue 없이 폐기
- `S3UploadVerificationService`(`domain`) — 검증 결과를 `s3_file`에 기록(트랜잭션은 UPDATE 한 문장에만)
- `S3ImageValidator.validateStoredImage` — 스토리지 스트림을 받아 `validateWithChecksum`과 같은 기준으로 전체 디코딩 검증
- `S3FilePort.markVerified`/`markVerificationFailed` — `S3RepositoryAdvance`의 QueryDSL 벌크 UPDATE 1건 (도메인 서비스가 호출, 이 큐 소비자·API 서버가 공유)
- `S3Config#s3Client` — 큐 소비자가 R2에서 파일을 내려받는 동기 `S3Client` 빈(path-style)
- `S3Service.confirmUploads`(`RabbitMqManager.processByType`, `case R2_OBJECT_UPLOAD`) — 웹훅을 outbox에서 이 큐로 바꾸기 전 적재된 레거시 `R2_OBJECT_UPLOAD` outbox 메시지와 그 전에 FAILED로 남은 inbox 행의 관리자 재실행만 타는 legacy 경로. 파일 내용은 보지 않고 `isUpdated`만 세운다(이미지 검증은 하지 않음)
- `@Transactional` + QueryDSL 벌크 업데이트라서 `S3RepositoryAdvance`가 직접 `entityManager.flush()/clear()`로 영속성 컨텍스트를 정리한다(엔티티 메서드 `S3File.toggleIsUpdated()`는 이 경로에서 쓰이지 않음)
- "presign만 발급받고 실제로 업로드하지 않은" 고아 `S3File` row(`isUpdated=false`, `verificationFailed=false`)를 정리하는 배치는 아직 없다 — 새 기능을 추가한다면 이 지점이 갭이다.

### `S3KeyUpdatedEvent`

`domain/S3KeyUpdatedEvent.java`에 `key/url/refId/refType`를 담는 이벤트 클래스가 정의돼 있지만, **발행(publish)하거나 구독(listen)하는 코드가 없다.** `R2ObjectUploadEvent`(§3에서 실제 쓰이는 MQ 이벤트)와 이름이 비슷해 혼동하기 쉬우니 주의 — 이건 죽은 코드이므로 참고만 하고 의존하지 말 것.

---

## 4. 파일 삭제

### 4-1. 단건 삭제 (`DELETE /s3`)

`S3Controller.requestDelete()` → `S3Service.deleteS3File(cdnUrl)`

```
extractKeyFromCdnUrl(cdnUrl)
  └─ "https://{cdnurl}/" 접두사와 불일치 → null 반환, 이후 아무 것도 안 함 (예외도 안 던짐)
        │
        ▼
S3Repo.findByKey(key)
  └─ 없으면 아무 것도 안 함
        │
        ▼
found.markDeleted()   ← S3File.deleted 를 true로 SET한다 (멱등 — 여러 번 호출해도 결과 동일)
```

> `S3File.markDeleted()`는 `deleted`를 항상 `true`로 SET한다(과거엔 토글이라 두 번 호출하면 삭제가 풀리는 버그가 있었으나 수정됨). 실제 S3 오브젝트를 지우는 코드는 없다(DB 플래그만 바뀜) — S3 버킷의 물리 삭제는 별도 라이프사이클 정책/배치에 위임된 것으로 보이며 이 서비스 코드 범위 밖이다.

### 4-2. 벌크 삭제 (`bulkDeleteByCdnUrls`, 도메인 서비스에서 호출)

공연/회원 등 다른 도메인이 자신의 삭제 로직 안에서 호출하는 내부 메서드. 예: `PerformanceUpdateService.deletePerformance()`가 포스터/크루 프로필 이미지 URL들을 모아 호출. 이쪽도 항상 `true`로 SET하므로 단건 삭제와 동일하게 멱등하다.

```
List<String> cdnUrls
        │
        ▼
각 URL → extractKeyFromCdnUrl()
  └─ CDN 도메인 불일치(예: Kopis 외부 포스터 URL) → null → 필터링되어 제외
        │
        ▼
S3RepositoryAdvance.bulkS3FIleDeleteByKeys(keys)
  UPDATE s3_file SET deleted = true WHERE key IN (:keys)
```

> 단건 삭제(`markDeleted()`)와 벌크 삭제(QueryDSL `UPDATE ... SET deleted = true`) 둘 다 항상 `true`로 SET하므로 동일하게 멱등하다.

---

## 5. 데이터 모델 (`s3_file` 테이블 / `S3File` 엔티티)

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK, identity | |
| `ref_type` | enum string | `S3RefType` |
| `key` | string, unique | S3 오브젝트 키 (`{folder}/{refType}/{uuid}.{ext}`) |
| `is_updated` | boolean, default false | presign 발급(false) → 업로드 검증 큐 소비자가 검증 통과시킨 업로드(true, §3-1) |
| `deleted` | boolean, default false | soft-delete 플래그. 단건/벌크 삭제 모두 항상 `true`로 SET(멱등, §4) |
| `verification_failed` | boolean, default false | 업로드 검증 큐 소비자가 검증했으나 이미지가 아니거나(위장·손상) 용량·해상도 제한을 넘어 거부한 경우 true (changelog 125) |
| `verification_failure_reason` | text, nullable | `verification_failed=true`일 때의 실패 사유 메시지 |

---

## 6. 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `s3file/S3Controller.java` | `/s3/presignurl` (POST, multipart), `/s3` (DELETE) |
| `s3file/S3Service.java` | presign 발급(v1/v2), key↔cdnUrl 변환, 삭제, `confirmUploads`(legacy outbox 경로의 `is_updated` 갱신, §3-1) |
| `s3file/S3V2Controller.java` | `/api/v2/s3/presignurl` (POST, JSON) — 파일 없이 체크섬·형식·크기를 받아 서명하는 v2 presign |
| `s3file/S3ImageValidator.java` | v1 presign 검증(매직바이트/5MB), v2 presign 검증(`validateDeclaredUpload`, 파일 없이 신고값만), 스토리지 파일 전체 디코딩 검증(`validateStoredImage`/`validateWithChecksum`, 해상도 제한·SHA-256 포함) |
| `s3file/service/S3UploadVerificationService.java` | 업로드된 스토리지 파일을 검증해 `s3_file`에 결과(통과/실패+사유) 기록 — 업로드 검증 큐 소비자가 호출 |
| `s3file/controller/R2WebhookController.java` | `/webhooks/r2/object-event` — Worker 웹훅 수신, 서명 검증 후 파싱, 업로드 검증 큐에 직접 발행(`R2UploadVerificationPublisher`, outbox 거치지 않음) |
| `s3file/R2WebhookSignatureVerifier.java` | 웹훅 HMAC-SHA256 서명·타임스탬프(±5분) 검증 |
| `s3file/event/R2ObjectUploadEvent.java` | 업로드 검증 큐에 실리는 페이로드(key/eventId) |
| `s3file/service/R2UploadVerificationPublisher.java` | 업로드 검증 큐(`r2.uploadVerification`)에 직접 발행, 브로커 confirm 대기(§3) |
| `s3file/listener/R2UploadVerificationListener.java` | 업로드 검증 큐 소비 → R2 다운로드 → `S3UploadVerificationService` 호출(§3-1) |
| `config/mq/UploadVerificationMqConfig.java` | `r2.uploadVerification` quorum 큐 선언 + 전용 컨슈머 컨테이너(prefetch 1·동시성 1) (§3-1) |
| `config/mq/MqConstants.java#UPLOAD_VERIFICATION_QUEUE` | 업로드 검증 큐 이름(`r2.uploadVerification`) 상수 |
| `s3file/S3Repo.java` / `S3RepositoryAdvance.java` | 단건/벌크 조회·갱신, `markVerified`/`markVerificationFailed` (QueryDSL) |
| `s3file/port/S3FilePort.java` / `adapter/S3FilePersistenceAdapter.java` | 검증 결과 기록 포트 — `markVerified`/`markVerificationFailed` 포함 |
| `s3file/domain/entitiy/S3File.java` | 엔티티 — `isUpdated`/`deleted` + `verificationFailed`/`verificationFailureReason`(§5) |
| `s3file/domain/S3RefType.java`, `domain/FileType.java` | 업로드 대상/파일 형식 enum |
| `s3file/dto/PresignRequest.java`, `PresignRequestV2.java`, `PresignResponse.java`, `PresignResponseV2.java`, `ValidatedImage.java`, `RequestDelete.java`, `R2WebhookEventDto.java` | 요청/응답/웹훅 페이로드 DTO. `PresignRequestV2`는 파일 없이 체크섬·MIME·크기만 담는 v2 전용 요청 |
| `config/infra/S3Config.java` | `S3Presigner` 빈(엔드포인트 오버라이드 포함) + 업로드 검증 큐 소비자가 쓰는 동기 `S3Client` 빈(path-style) |
| `config/mq/OutboxQueue.java#isConsumedByImageWorker` | 레거시 `outbox.R2_OBJECT_UPLOAD` 큐는 API 서버 컨슈머 기동에서 제외(새 플로우는 이 큐를 쓰지 않음) |
| `config/mq/RabbitMqManager.java#processByType`(`case R2_OBJECT_UPLOAD`) | legacy 경로 — `S3Service.confirmUploads` 호출(§3-1 참고, 업로드 검증 큐 전환 전 적재분/관리자 재실행용) |
| `db/changelog/changes/125-add-s3-file-verification.sql` | `s3_file.verification_failed`/`verification_failure_reason` 컬럼 추가 |

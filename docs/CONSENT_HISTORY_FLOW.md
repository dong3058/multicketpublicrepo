# 약관 동의 저장·조회

> 파일 위치: `docs/CONSENT_HISTORY_FLOW.md`
> 설계 배경(왜 문서/동의 상태를 분리했는지, 왜 벌크 UPDATE인지, 캐시 무효화가 왜 회원 캐시까지
> 지우는지 등)은 문서가 아니라 `ConsentDocument`/`ConsentDocumentService`/`MemberConsent`/
> `MemberConsentRepository`/`ConsentDocumentRedisService`의 클래스·메서드 주석과
> `db/changelog/changes/065-add-member-consent-history.sql` 참고.

약관 "본문"(`ConsentDocument`, 관리자가 등록)과 회원의 "동의 상태"(`MemberConsent`, 타입당 현재
상태 하나)를 분리해서 관리한다. 약관 타입 4종(`ConsentType`): `SERVICE_TERMS`·`PRIVACY_POLICY`·
`AGE_OVER_14`(회원가입 필수)·`MARKETING`(선택).

## 1. 관리자 — 약관 본문 등록/조회

```
POST /admin/consent-document  { type, content }
        │
        ▼
ConsentDocumentService.register(request)
        │
        ▼
consentDocumentRepository.findByTypeAndDeletedFalse(type)
  ├─ 있음 → nextVersion = 그 문서.version + 0.1
  └─ 없음 → nextVersion = 1.0(FIRST_VERSION)
        │
        ▼
새 ConsentDocument 저장
        │
        ▼
기존 현재 버전이 있었으면:
  old.markDeleted()  +  memberConsentRepository.resetAgreedByType(type, new)
    ← 그 타입에 agreed=true였던 회원 전원을 벌크 UPDATE로 agreed=false (agreedAt은 보존)
        │
        ▼
consentCacheGenerationRepository.save(new ConsentCacheGeneration(replacement))
  ← 새 세대 번호(= 이 행의 id) 발급
        │
        ▼
OutboxEventPublisher.publish(CONSENT_DOCUMENT_CACHE_EVICT, ConsentDocumentCacheEvictEvent(generation))
        │
        ▼
200 (본문 없음)


GET /admin/consent-document?cursorId=          GET /admin/consent-document/{id}
        │                                              │
        ▼                                              ▼
ConsentDocumentService.getAdminList(request)  ConsentDocumentService.getDetail(id)
  폐기분 포함 전체 이력, id 내림차순 커서          폐기(deleted=true)된 과거 버전도 조회 가능
        │                                              │
        ▼                                              ▼
ConsentDocumentListResponse                    ConsentDocumentResponse
```

**관련 컴포넌트**
- `ConsentDocumentService.register` — 등록·교체(구 "수정")를 하나로 합친 단일 프로세스
- `MemberConsentRepository.resetAgreedByType` — 영향받는 회원의 동의 상태를 엔티티 로딩 없이 벌크 UPDATE로 초기화
- `ConsentCacheGeneration`/`ConsentCacheGenerationRepository` — 호출마다 새 행을 추가해 세대 번호를 발급하는 append-only 카운터
- `OutboxEventPublisher` / `OutboxEventType.CONSENT_DOCUMENT_CACHE_EVICT` — 문서 교체와 같은 트랜잭션에서 세대 번호를 실은 캐시 무효화 이벤트 적재

---

## 2. 공개 — 현재 약관 본문 목록 조회 (캐시)

```
GET /consent-document   [인증 불필요]
        │
        ▼
ConsentDocumentService.getCurrentDocuments()
        │
        ▼
ConsentDocumentRedisService.getCurrentDocuments()  ← Redis 캐시(TTL 24시간) 조회
  ├─ 히트 → 그대로 반환
  └─ 미스 → consentDocumentRepository.findAllByDeletedFalse() (타입별 최대 1건)
              → saveCurrentDocuments()로 캐시 재적재 → 반환


CDC → RabbitMQ(outboxEventQueue) → RabbitMqManager
        │
        ▼
CONSENT_DOCUMENT_CACHE_EVICT 소비 → ConsentDocumentRedisService.evictCurrentDocuments(generation)
        │
        ├─ stringRedisTemplate.unlink("consent-document:current")
        │
        ▼
RedisUserInfoService.rotateMemberInfoGeneration(generation)
        │
        ▼
currentGeneration()  ← 전환 직전까지의 세대(로컬 캐시, 비어있으면 DB 폴백)를 "직전 세대"로 간주
        │
        ▼
generationLocalCache.put("current", generation)  ← 로컬 캐시를 새 세대로 즉시 교체
        │
        ▼
RedisUserInfoService.evictKeysByPattern("member-info-key-{직전 세대}-*")
        │
        ▼
connection.scan(ScanOptions.scanOptions().match(pattern).count(SCAN_BATCH_SIZE).build())  ← 커서 오픈
        │
        ▼
cursor.hasNext() 반복  (이 connection은 SCAN 전용 — flushUnlink와는 커넥션을 공유하지 않음)
  ├─ true  → buffer.add(cursor.next())
  │             └─ buffer.size() >= SCAN_BATCH_SIZE → flushUnlink(buffer)
  └─ false(커서 소진) → 반복 종료
        │
        ▼
flushUnlink(buffer)  ← 종료 후 남은 버퍼(SCAN_BATCH_SIZE 미만)를 한 번 더 flush


flushUnlink(buffer)
        │
        ▼
buffer.isEmpty()
  ├─ true  → return (아무 것도 하지 않음)
  └─ false
        │
        ▼
redisTemplate.execute(RedisCallback)  ← SCAN용 connection과 별개로 새 connection을 빌림
        │
        ▼
connection.unlink(buffer.toArray(new byte[0][]))  ← 버퍼 전체를 UNLINK 명령 하나로 한 번에 삭제
        │
        ▼
콜백 종료 → redisTemplate이 finally에서 이 connection을 반납
        │
        ▼
buffer.clear()
```

**관련 컴포넌트**
- `ConsentDocumentController` — `GET /consent-document`, 인증 불필요
- `ConsentDocumentRedisService` — 공개 문서 목록 캐시 무효화 + 회원 정보 캐시 세대 전환 위임
- `ConsentCacheGeneration`/`ConsentCacheGenerationRepository` — 세대 번호를 발급하는 append-only 카운터 테이블
- `RedisUserInfoService.rotateMemberInfoGeneration` — 로컬 캐시를 새 세대로 즉시 교체 + 직전 세대 키만 무효화 호출
- `RedisUserInfoService.currentGeneration`/`loadGenerationFromDb` — 세대 조회 경로: 로컬(Caffeine) 캐시 → (미스 시) `ConsentCacheGenerationRepository.findTopByOrderByIdDesc`(DB)
- `RedisUserInfoService.evictKeysByPattern` — SCAN 커서를 애플리케이션 레벨에서 순회하며 버퍼링, 임계치 도달 시 `flushUnlink`로 batch UNLINK 발행
- `RedisUserInfoService.flushUnlink` — SCAN과 별개의 connection을 빌려 버퍼 전체를 UNLINK 명령 하나로 지우고 반납

---

## 3. 회원 가입 시 동의 저장 (로컬 가입)

```
MemberService.create(request)   { ..., consents: [{documentId, agreed}] }
        │
        ▼
memberAdvanceRepository.saveMember(...)
        │
        ▼
MemberConsentService.saveSignupConsents(member, request.getConsents())
  ├─ consents가 null/빈 배열 → 아무것도 안 함(가입 통과, 동의는 로그인 후 §4의 POST /api/v1/member/consent로)
  └─ consents가 있음
        │
        ▼
필수 3종(SERVICE_TERMS/PRIVACY_POLICY/AGE_OVER_14)이 전부 agreed=true로 제출됐는가?
  └─ 아니면(false이거나 목록에서 빠짐) → IllegalArgumentException("필수 약관에 동의해야 회원가입할 수 있습니다") → 400, 회원 저장 트랜잭션 롤백
        ▼
upsertAll(member, consents)  ← 회원·타입별 현재 상태로 저장
```

**관련 컴포넌트**
- `MemberConsentService.saveSignupConsents` — 로컬 가입 전용, 동의 목록은 선택이고, 목록이 있으면 필수 3종 전부 agreed=true를 검증
- OAuth2 가입은 가입 시점에 별도 동의 단계가 없어(`SocialAuthService.login`이 첫 로그인 시 곧바로 회원 생성) 이 경로를 타지 않음 — 아래 §4로 처리

---

## 4. 로그인 이후 동의 기록/조회

```
POST /api/v1/member/consent  { consents: [{documentId, agreed}] }
        │
        ▼
MemberService.recordConsents(consents)
        │
        ▼
MemberConsentService.recordConsents(member, consents)  ← 필수 항목 검증 없음
        │
        ▼
upsertAll(member, consents)
  findByMember_IdAndType(memberId, type)
    ├─ 있음 → existing.applyConsent(agreed, document)
    └─ 없음 → 새 MemberConsent 저장
        │
        ▼
200 (본문 없음)


GET /api/v1/member/consent                        GET /api/v1/member/me
        │                                              │
        ▼                                              ▼
MemberService.getConsentHistory()             MemberService.readMeService()
        │                                              │
        ▼                                              ▼
MemberConsentService.getHistory(memberId)      MemberResponse(member, getHistory(memberId).getData())
  타입별 현재 상태(최대 4건)                       ← 자기 조회에서만 consents를 채움
```

**관련 컴포넌트**
- `MemberConsentService.recordConsents`/`getHistory` — 사후 기록(재동의/철회) 및 회원 본인 조회
- `MemberConsent.applyConsent` — `agreed=true`로 전환될 때만 `agreedAt` 갱신, 철회 시엔 보존
- `MemberResponse` — 기존 단일 인자 생성자는 `consents` 빈 리스트로 위임, `readMeService()`만 실제 값을 채움

---

## 데이터 모델

**`consent_document`**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | |
| `type` | enum string | `ConsentType` |
| `content` | text | 약관 본문 |
| `version` | numeric(6,1) | 서버가 자동 계산(직전 버전 + 0.1, 최초 1.0) |
| `deleted` | boolean | 타입별로 `false`인 행이 항상 정확히 하나(현재 버전) |

**`member_consent`**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | |
| `member_id` / `type` | FK / enum string | `(member_id, type)` UNIQUE — 더 이상 append-only 이력 아님 |
| `agreed` | boolean | 현재 동의 상태 |
| `document_id` | FK(`consent_document`) | 마지막으로 연결된 대상 문서 |
| `agreed_at` | timestamp, nullable | `agreed=true`로 실제 동의한 마지막 시각만 갱신, 철회/관리자 초기화에도 보존 |

**`consent_cache_generation`**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | 이 값 자체가 회원 정보 캐시의 "세대 번호" |
| `consent_document_id` | FK(`consent_document`) | 어떤 문서 교체가 이 세대를 만들었는지 |

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `consent/ConsentType.java` | 약관 타입 4종 |
| `consent/ConsentDocument.java`, `ConsentDocumentRepository.java`, `ConsentDocumentService.java`, `ConsentDocumentController.java` | 약관 본문 등록/조회 |
| `consent/MemberConsent.java`, `MemberConsentRepository.java`, `MemberConsentService.java` | 회원 동의 상태 upsert/조회 |
| `consent/ConsentCacheGeneration.java`, `ConsentCacheGenerationRepository.java` | 회원 정보 캐시 세대 번호를 발급하는 append-only 카운터 |
| `consent/dto/*` | 요청/응답 DTO |
| `redis/ConsentDocumentRedisService.java` | 공개 문서 목록 캐시 무효화 + 회원 정보 캐시 세대 전환 위임 |
| `redis/RedisUserInfoService.java` | `memberInfoKey`(세대를 붙여 회원 정보 캐시 키를 조립), `currentGeneration`(로컬 캐시→DB 순), `rotateMemberInfoGeneration`(로컬 캐시 교체 + 직전 세대만 무효화), `evictKeysByPattern`(SCAN+pipeline UNLINK) |
| `event/event/ConsentDocumentCacheEvictEvent.java`(세대 번호 payload), `outbox/OutboxEventType.java`(`CONSENT_DOCUMENT_CACHE_EVICT`), `config/RabbitMqManager.java` | 캐시 무효화 이벤트 발행/소비 |
| `member/dto/MemberCreateRequest.java` | `consents` 필드(로컬 가입) |
| `member/dto/MemberResponse.java` | `consents` 필드(자기 조회 시에만 채움) |
| `member/service/MemberService.java` | `create`/`recordConsents`/`getConsentHistory`/`readMeService` |
| `member/controller/MemberController.java` | `POST/GET /api/v1/member/consent` |
| `admin/AdminController.java` | `POST/GET/GET{id} /admin/consent-document` (PATCH 없음 — 등록 API 하나로 통합) |
| `db/changelog/changes/065-add-member-consent-history.sql` | `consent_document`/`member_consent` 테이블 생성 + 4개 타입 플레이스홀더 문서 시드 |
| `db/changelog/changes/086-add-consent-cache-generation.sql` | `consent_cache_generation` 테이블 생성 |

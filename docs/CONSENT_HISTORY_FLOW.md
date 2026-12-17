# 약관 동의 저장·조회 (Consent History)

> 파일 위치: `docs/CONSENT_HISTORY_FLOW.md`
> 관련 코드: `com.yeogong.demo.consent.*`
> 설계 이유(등록·수정을 하나로 합친 이유, 벌크 UPDATE인 이유, `agreedAt` 보존 규칙 등)는
> `ConsentDocument`/`ConsentDocumentService`/`MemberConsent`/`MemberConsentRepository`/
> `ConsentDocumentRedisService`/`RedisUserInfoService`의 클래스·메서드 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| 약관 타입 (`ConsentType`) | `SERVICE_TERMS` / `PRIVACY_POLICY` / `AGE_OVER_14` / `MARKETING` |
| 가입 시 필수 (`MemberConsentService.REQUIRED_AT_SIGNUP`) | `SERVICE_TERMS`·`PRIVACY_POLICY`·`AGE_OVER_14` 전부 agreed=true |
| 가입 시 선택 | `MARKETING`만 |
| 테이블 분리 | `consent_document`(약관 본문, 타입별 버전 이력) / `member_consent`(회원·타입별 "현재 상태" 1건) |
| 버전 관리 | `ConsentDocument.version` — 같은 타입 등록마다 직전 버전 + 0.1(최초 1.0)로 서버 자동 계산. 교체된 이전 버전은 하드 삭제 없이 `deleted=true`로 보존 |
| out port | `ConsentPort`(저장소, 구현 `ConsentPersistenceAdapter`) / `ConsentDocumentCache`(Redis, 구현 `ConsentDocumentRedisService`) |
| 회원 탈퇴 | `member_consent` 행은 하드 삭제, `consent_document`는 영향 없음(§6) |

## 1. 관리자 — 약관 본문 등록

진입점: `POST /admin/consent-document`

```
AdminController.registerConsentDocument(request)
        │
        ▼
ConsentDocumentService.register(request)   [@Transactional]
        │
        ▼
consentPort.findByTypeAndDeletedFalse(type)
  ├─ 있음 → nextVersion = 그 문서.version + 0.1
  └─ 없음 → nextVersion = 1.0
        │
        ▼
replacement = consentPort.save(new ConsentDocument(type, content, nextVersion))
        │
        ▼
기존 현재 버전이 있었으면
  old.markDeleted()
  consentPort.resetAgreedByType(type, replacement)
    └─ 그 타입에 agreed=true였던 회원 전원 UPDATE agreed=false (document만 교체, agreedAt 보존)
        │
        ▼
consentPort.save(new ConsentCacheGeneration(replacement))   ← 세대 번호(id) 발급
        │
        ▼
outboxEventPublisher.publish(CONSENT_DOCUMENT_CACHE_EVICT, ConsentDocumentCacheEvictEvent(generation))
        │
        ▼
200 (본문 없음)
```

**관련 컴포넌트**
- `ConsentDocumentService.register` — 등록·교체를 하나로 합친 단일 프로세스
- `ConsentPort.resetAgreedByType` → `MemberConsentRepository.resetAgreedByType` — 영향받는 회원을 엔티티 로딩 없이 벌크 UPDATE
- `ConsentCacheGeneration` — 호출마다 새 행을 추가해 세대 번호를 발급하는 append-only 카운터
- `OutboxEventPublisher` / `OutboxEventType.CONSENT_DOCUMENT_CACHE_EVICT` — 문서 교체와 같은 트랜잭션에서 캐시 무효화 이벤트 적재

## 2. 관리자 — 약관 본문 이력 조회

진입점: `GET /admin/consent-document?cursorId=`, `GET /admin/consent-document/{id}`

```
GET /admin/consent-document?cursorId=             GET /admin/consent-document/{id}
        │                                                 │
        ▼                                                 ▼
ConsentDocumentService.getAdminList(request)      ConsentDocumentService.getDetail(id)
  cursorId=0 → Long.MAX_VALUE                       consentPort.findById(id)
  consentPort.findPageByCursor(cursor, 11건)          폐기(deleted=true)된 과거 버전도 조회 가능
  id 내림차순, 11번째 행 존재 시 hasNext=true           없음 → ResourceNotFoundException(404)
        │                                                 │
        ▼                                                 ▼
ConsentDocumentListResponse(최대 10건, hasNext)     ConsentDocumentResponse
```

**관련 컴포넌트**
- `ConsentDocumentService.getAdminList`/`getDetail` — 폐기분 포함 전체 이력 조회(공개 API와 달리 `deleted=true`도 노출)

## 3. 공개 — 현재 약관 본문 목록 조회 (캐시)

진입점: `GET /consent-document` (인증 불필요)

```
ConsentDocumentService.getCurrentDocuments()
        │
        ▼
consentDocumentCache.getCurrentDocuments()   ← Redis 캐시(TTL 24시간)
  ├─ 히트 → 그대로 반환
  └─ 미스 → consentPort.findAllByDeletedFalse() (타입별 최대 1건)
              → saveCurrentDocuments()로 캐시 재적재 → 반환
```

```
CDC → RabbitMQ(outboxEventQueue) → RabbitMqManager.processByType
        │
        ▼  case CONSENT_DOCUMENT_CACHE_EVICT
ConsentDocumentRedisService.evictCurrentDocuments(generation)
  ├─ stringRedisTemplate.unlink("consent-document:current")
  └─ RedisUserInfoService.rotateMemberInfoGeneration(generation)
        │
        ▼
oldGeneration = currentGeneration()(로컬 Caffeine 캐시, 미스 시 DB의 최신 세대 행 폴백)
generationLocalCache.put(newGeneration)   ← 로컬 캐시 즉시 교체
        │
        ▼
evictKeysByPattern("member-info-key-{oldGeneration}-*")
  SCAN(count=500) 반복 → 버퍼 500개 찰 때마다 flushUnlink → 종료 후 잔여분 1회 더 flush
        │
        ▼
flushUnlink: SCAN과 별개 connection으로 버퍼 전체를 UNLINK 한 번에 실행
```

**관련 컴포넌트**
- `ConsentDocumentController` — `GET /consent-document`, 인증 불필요
- `ConsentDocumentCache`(port) / `ConsentDocumentRedisService`(구현, infra) — 공개 문서 캐시 + 회원 정보 캐시 세대 전환 위임
- `ConsentCacheGenerationRepository.findTopByOrderByIdDesc` — 로컬 캐시 미스 시 DB 폴백으로 현재 세대 조회
- `RedisUserInfoService.rotateMemberInfoGeneration`/`evictKeysByPattern`/`flushUnlink` — 세대 교체 + 직전 세대 키만 SCAN+batch UNLINK

## 4. 회원가입 시 동의 저장 (로컬 가입)

진입점: `POST /member/request/signUp` `{ ..., consents: [{documentId, agreed}] }`

```
MemberService.create(request)
        │
        ▼
memberAdvanceRepository.saveMember(...)
        │
        ▼
MemberConsentService.saveSignupConsents(member, request.getConsents())   [@Transactional]
  ├─ consents가 null/빈 배열 → 아무것도 안 함(가입은 통과, 동의는 로그인 후 §5로)
  └─ consents 있음
        │
        ▼
agreedTypes = agreed=true인 항목들의 documentId → consentPort.findById → type
        │
        ▼
agreedTypes ⊇ REQUIRED_AT_SIGNUP(SERVICE_TERMS/PRIVACY_POLICY/AGE_OVER_14) ?
  └─ 아니면 → IllegalArgumentException("필수 약관에 동의해야 회원가입할 수 있습니다") → 400, 회원 저장 트랜잭션 롤백
        │
        ▼
upsertAll(member, consents)
```

**관련 컴포넌트**
- `MemberConsentService.saveSignupConsents` — 로컬 가입 전용, 목록이 있으면 필수 3종 전부 agreed=true를 검증
- OAuth2 가입(`SocialAuthService.login`, 첫 로그인 시 즉시 회원 생성)은 이 경로를 타지 않음 — §5로 처리

## 5. 로그인 이후 동의 기록/조회

진입점: `POST`/`GET /member/consent`, `GET /member/me`

```
POST /member/consent {consents:[...]}              GET /member/consent
        │                                                 │
        ▼                                                 ▼
MemberService.recordConsents(consents)            MemberService.getConsentHistory()
        │                                                 │
        ▼                                                 ▼
MemberConsentService.recordConsents(member, consents)     MemberConsentService.getHistory(memberId)
  [@Transactional, 필수 항목 검증 없음]                       consentPort.findByMember_Id(memberId)
        │                                                   타입별 현재 상태(최대 4건)
        ▼                                                 │
upsertAll(member, consents)                               ▼
  consentPort.findByMember_IdAndType(memberId, type)    ConsentHistoryResponse
    ├─ 있음 → existing.applyConsent(agreed, document)
    └─ 없음 → consentPort.save(new MemberConsent(...))
        │
        ▼
200 (본문 없음)


GET /member/me
        │
        ▼
MemberService.readMeService()
        │
        ▼
new MemberResponse(member, memberConsentService.getHistory(memberId).getData(), ...)
  ← 자기 조회에서만 consents를 채움(다른 생성자는 빈 리스트)
```

**관련 컴포넌트**
- `MemberConsentService.recordConsents`/`getHistory` — 사후 기록(재동의/철회) 및 회원 본인 조회
- `MemberConsent.applyConsent` — `agreed=true`로 전환될 때만 `agreedAt` 갱신, 철회 시엔 보존
- `MemberResponse` — `readMeService()`만 실제 `consents` 값을 채움

## 6. 회원 탈퇴 시 삭제

진입점: `MemberWithdrawalCleanupService.deletePersonalData`(탈퇴 요청 트랜잭션) / `purgeMember`(MQ 후처리 마지막 단계)

```
deletePersonalData(memberId)   [@Transactional]
        │
        ▼
consentPort.deleteAllByMemberId(memberId)
  → MemberConsentRepository: DELETE FROM MemberConsent WHERE member.id = :memberId
        │
        ▼
(consent_document는 영향 없음 — 약관 본문은 회원과 무관하게 보존)


purgeMember(memberId)   [@Transactional, MQ 후처리 마지막 단계]
        │
        ▼
member가 없음/DELETED 아님 → 그대로 종료(탈퇴 흐름 아님)
        │
        ▼
deletePersonalData(memberId) 재호출(요청 이후 남은 행 정리) → businessAuthPort.deleteAllByMemberId → memberPort.delete
```

**관련 컴포넌트**
- `MemberWithdrawalCleanupService` — `member_consent`는 회원 개인 전용 데이터로 하드 삭제 대상, `consent_document`는 삭제 대상 아님

## 데이터 모델

**`consent_document`**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | |
| `type` | enum string | `ConsentType` |
| `content` | text | 약관 본문 |
| `version` | numeric(6,1) | 서버 자동 계산(직전 버전 + 0.1, 최초 1.0) |
| `deleted` | boolean | 타입별로 `false`인 행이 항상 정확히 하나(현재 버전), 과거 버전은 하드 삭제 없이 `true`로 보존 |

**`member_consent`**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | |
| `member_id` | FK(`member`), NOT NULL | 회원 탈퇴 시 행째 하드 삭제(§6) |
| `type` | enum string | `(member_id, type)` UNIQUE — 타입당 현재 상태 1건 |
| `agreed` | boolean | 현재 동의 상태 |
| `document_id` | FK(`consent_document`), NOT NULL | 마지막으로 연결된 대상 문서 |
| `agreed_at` | timestamp, nullable | `agreed=true`로 실제 동의한 마지막 시각만 갱신, 철회·관리자 초기화에도 보존 |

**`consent_cache_generation`**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | PK | 이 값 자체가 회원 정보 캐시의 세대 번호 |
| `consent_document_id` | FK(`consent_document`) | 어떤 문서 교체가 이 세대를 만들었는지 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `consent/ConsentType.java` | 약관 타입 4종 |
| `consent/ConsentDocument.java` | 약관 본문 엔티티 |
| `consent/MemberConsent.java` | 회원·타입별 현재 동의 상태 엔티티 |
| `consent/ConsentCacheGeneration.java`, `ConsentCacheGenerationRepository.java` | 회원 정보 캐시 세대 번호 발급(append-only 카운터) |
| `consent/port/ConsentPort.java`, `consent/adapter/ConsentPersistenceAdapter.java` | 저장소 out port·구현 |
| `consent/port/ConsentDocumentCache.java` | 공개 문서 캐시 out port(구현은 infra) |
| `consent/repository/ConsentDocumentRepository.java`, `MemberConsentRepository.java` | JPA — 커서 조회, 벌크 UPDATE/DELETE |
| `consent/dto/*` | 요청/응답 DTO |
| `consent/service/ConsentDocumentService.java` | 약관 본문 등록/조회(§1·§2·§3) |
| `consent/service/MemberConsentService.java` | 가입 시 동의 검증·저장, 사후 기록/조회(§4·§5) |
| `consent/controller/ConsentDocumentController.java` | `GET /consent-document` (app) |
| `admin/AdminController.java` | `POST`/`GET`/`GET{id} /admin/consent-document` (PATCH 없음, app) |
| `member/controller/MemberController.java` | `POST /member/request/signUp`, `POST`/`GET /member/consent` (app) |
| `member/service/MemberService.java` | `create`/`recordConsents`/`getConsentHistory`/`readMeService` |
| `member/dto/MemberCreateRequest.java` | `consents` 필드(로컬 가입, 선택) |
| `member/dto/MemberResponse.java` | `consents` 필드(자기 조회에서만 채움) |
| `member/service/MemberWithdrawalCleanupService.java` | 탈퇴 시 `member_consent` 하드 삭제(§6) |
| `redis/service/ConsentDocumentRedisService.java` | `ConsentDocumentCache` 구현 — 공개 캐시 무효화 + 회원 정보 캐시 세대 전환 위임 (infra) |
| `redis/service/RedisUserInfoService.java` | `memberInfoKey`(세대 포함 키 조립), `currentGeneration`, `rotateMemberInfoGeneration`, `evictKeysByPattern`/`flushUnlink` (infra) |
| `event/event/ConsentDocumentCacheEvictEvent.java` | 캐시 무효화 outbox payload(세대 번호) |
| `outbox/OutboxEventType.java`(`CONSENT_DOCUMENT_CACHE_EVICT`) | 이벤트 타입 정의 |
| `config/mq/RabbitMqManager.java` | outbox 이벤트 소비 → `ConsentDocumentRedisService.evictCurrentDocuments` 호출 (infra) |
| `db/changelog/changes/065-add-member-consent-history.sql` | `consent_document`/`member_consent` 테이블 생성 + 4개 타입 플레이스홀더 문서 시드 |
| `db/changelog/changes/086-add-consent-cache-generation.sql` | `consent_cache_generation` 테이블 생성 |

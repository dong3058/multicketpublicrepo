# 계좌 인증(business-auth) — KG이니시스 계좌인증서비스(acctchk) 연동

> 파일 위치: `docs/BUSINESS_AUTH_ACCOUNT_VERIFICATION_DEV.md`
> 관련 코드: `com.yeogong.demo.member.business.*`, `com.yeogong.demo.payment.service.{IniAcctChkClient,PlatformPartnerClientService,IniAmlPartnerClient,IniServiceAvailabilityGuard}`
> 설계 이유(mTxid TTL, SSRF 방지, 예금주명을 요청으로 안 받는 이유, KG이니시스 임시 비활성화 조치 등)는 문서가 아니라
> `BusinessAuthService`/`BusinessAuthController`/`Member`/`IdentityVerificationService#verifyIdentity`/
> `IniAcctChkClient`/`IniAmlPartnerClient`/`AccountVerificationRedisService`의 클래스·메서드 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| 베이스 경로 | 전역 `/api/v1` prefix(`ApiVersionPathConfig`) + `@RequestMapping("/business-auth")` |
| KG이니시스 임시 비활성화 | `submit`/`update`/`confirmVerification` 3곳만 `IniServiceAvailabilityGuard`로 항상 503(`getMine`은 DB만 조회해 제외) |
| mTxid | UUID 하이픈 제거 앞 20자, Redis TTL 10분(`AccountVerificationRedisService`, 키 `businessAuth:accountVerify:{mTxid}`) |
| 예금주명 | 요청 필드 없음 — 본인인증된 `Member.name`(`verifiedName()`)을 그대로 사용 |
| 대상 | `MemberType.CREATOR` 전원(화이트리스트 가입 여부 무관) |
| 파트너명 길이 | UTF-8 50바이트 이하(`BusinessAuthService.MAX_PARTNER_NAME_BYTES`) |
| 정보등록 API | KG이니시스 AML "정보등록" POST `/rest/api/openmall/upsert`(`IniAmlPartnerClient`) — PortOne 플랫폼 파트너 API 대체 |
| 이 백엔드의 담당 범위 | acctchk STEP3(결과조회 요청)/STEP4(결과조회 응답)만 — STEP1(팝업)/STEP2(결과 수신)는 프론트엔드/앱 |
| `IniServiceAvailabilityGuard` 적용 범위 | acctchk(계좌인증)만 — AML "정보등록"/"지급요청"(`PlatformPartnerClientService`/`PlatformTransferClientService`)은 2026-11-27부터 가드 대상 아님 |

## 1. 신규 제출(POST) / 수정(PATCH) — mTxid 발급

```
POST /api/v1/business-auth  { bankCode, accountNumber, partnerName }
        │
        ▼
BusinessAuthController.submit → IniServiceAvailabilityGuard.assertAvailable()   ← 임시 조치 기간엔 여기서 항상 503
        │
        ▼
BusinessAuthService.initiateSubmit(request)   [@Transactional]
        │
        ▼
requireCurrentCreator()                         memberType != CREATOR → AccessForbiddenException(403)
validatePartnerName(partnerName)                 UTF-8 50byte 초과 → IllegalArgumentException(400)
        │
        ▼
businessAuthPort.existsByMemberId(member.getId())
  └─ 이미 있음 → ResourceConflictException("PATCH를 이용해주세요", 409)
        │
        ▼
validatePartnerFields(member, request) → PartnerFieldRules.validate(member.verifiedName(), accountNumber,
                                                                      phoneNumber, email, member.verifiedBirthDateYyyyMmDd())
  ├─ Member.name/생년월일 없음(본인인증 미완료) → IllegalArgumentException(400)
  └─ Base64 인코딩 후 길이 초과(대표자 30·예금주 50·계좌 20·휴대전화 20·이메일 60byte),
     예금주명 허용 문자 위반, 계좌·휴대전화 숫자 외 문자, 생년월일 yyyyMMdd 아님 → IllegalArgumentException(400)
        │
        ▼
initiate(member, request, isUpdate=false)
  └─ AccountVerificationRedisService.save(mTxid, PendingAccountVerification)   TTL 10분
        │
        ▼
BusinessAuthSubmitResult.verificationRequired(mTxid)


PATCH /api/v1/business-auth  { bankCode, accountNumber, partnerName }
        │
        ▼
BusinessAuthController.update → IniServiceAvailabilityGuard.assertAvailable()
        │
        ▼
BusinessAuthService.initiateUpdate(request)   [@Transactional]
        │
        ▼
validatePartnerName / validatePartnerFields           (위와 동일한 검증)
businessAuthPort.findByMemberIdAndDeletedFalse(member.getId())
  └─ 없음 → ResourceNotFoundException("등록된 계좌 인증이 없어 수정할 수 없습니다")
        │
        ▼
nameChangedSinceLastAuth = !member.getBusinessAuthCompleted()
accountInfoUnchanged = !nameChangedSinceLastAuth
    && accountNumber/bankCode가 기존 BusinessAuth와 동일
        │
        ├─ accountInfoUnchanged=true
        │     → businessAuth.update() + updatePartnerName() 즉시 반영
        │       + member.completeBusinessAuth() + memberCacheRefresher.refreshAfterCommit(memberId)
        │     → BusinessAuthSubmitResult.completed(summary)
        │
        └─ accountInfoUnchanged=false
              → initiate(member, request, isUpdate=true)
              → BusinessAuthSubmitResult.verificationRequired(mTxid)
```

| 결정 | 내용 |
|---|---|
| 재인증 생략 조건 | 계좌번호·은행코드가 기존과 동일 **그리고** 실명 변경으로 인한 리셋이 없었을 때만. 파트너명만 바뀌는 경우는 이 조건에 포함 — 재인증 없이 즉시 반영 |
| 캐시 갱신 방식 | outbox(CDC)가 아니라 `MemberCacheRefresher.refreshAfterCommit` — 커밋 후 짧은 `REQUIRES_NEW` 트랜잭션으로 Redis 회원 캐시만 직접 갱신 |

**관련 컴포넌트**
- `BusinessAuthService.initiateSubmit`/`initiateUpdate` — 제출 접수, 재인증 필요 여부 판단
- `IniServiceAvailabilityGuard` — KG이니시스 계좌인증(acctchk) 임시 비활성화 가드(3개 엔드포인트 전부 503)
- `PartnerFieldRules` — 이니시스 "정보등록" 필드 길이(Base64 인코딩 후 기준, 생년월일만 평문 8자리)·허용 문자 규칙
- `AccountVerificationRedisService` — 대기 세션(mTxid) 저장/조회(`TicketOrderCacheService`의 구매 세션 패턴과 동일 구조)
- `MemberCacheRefresher.refreshAfterCommit` — 회원 캐시 즉시 갱신(outbox 아님)

---

## 2. 확인(STEP3/4 결과조회) → 저장 + 파트너 등록/수정

```
POST /api/v1/business-auth/verification/confirm  { mTxid, authReqUrl, txid }
        │
        ▼
BusinessAuthController.confirmVerification → IniServiceAvailabilityGuard.assertAvailable()
        │
        ▼
BusinessAuthService.confirmVerification(mTxid, authReqUrl, txid)   [메서드 자체엔 트랜잭션 없음]
        │
        ▼
AccountVerificationRedisService.getAndDelete(mTxid)   ← 원자적 GET+DEL(Lua)
  └─ 없음(만료/중복) → CompletionResult.EXPIRED_OR_DUPLICATE
        │
        ▼
pending.memberId() != 로그인 회원 id
  └─ 불일치 → CompletionResult.FAILED
        │
        ▼
IniAcctChkClient.queryResult(authReqUrl, txid)   ← STEP3(서버-서버 HTTPS POST), authReqUrl이 acctchk 도메인인지 검증(SSRF 방지)
  └─ resultCode != "0000" → CompletionResult.FAILED
        │
        ▼
┌─ BusinessAuthWriteService.applyVerifiedPartner(memberId, pending)  [@Transactional] ──────────┐
│  pending.isUpdate()                                                                             │
│   ├─ true  → businessAuth.update()+updatePartnerName()+markPending()                            │
│   │          outboxEventPublisher.publish(PLATFORM_PARTNER_UPDATE, PlatformPartnerRegistrationEvent) │
│   └─ false → businessAuthPort.save(새 BusinessAuth, registrationStatus=PENDING)                 │
│              outboxEventPublisher.publish(PLATFORM_PARTNER_REGISTER, PlatformPartnerRegistrationEvent) │
└───────────────────────────────────────────────────────────────────────────────────────────────┘
        │
        ▼
CompletionResult.SUCCESS → BusinessAuthController가 businessAuthService.getMine() 응답 반환
        │
        ▼  (커밋 → CDC → RabbitMQ outboxEventQueue, OUTBOX_CDC_FLOW_DEV.md 참고)
RabbitMqManager.processByType
  case PLATFORM_PARTNER_REGISTER → BusinessAuthService.processRegistration(businessAuthId, memberId, partnerName)
  case PLATFORM_PARTNER_UPDATE   → BusinessAuthService.processUpdate(businessAuthId, memberId, partnerName)
        │
        ▼
processPartnerCall(...)   [메서드 자체엔 트랜잭션 없음]
  businessAuthPort.findById / memberPort.findById
  └─ BusinessAuth 삭제됐거나 Member 없음 → 로그만 남기고 스킵
        │
        ▼
try: PlatformPartnerClientService.registerPartnerIfAbsent() / updatePartner()
  │     ↳ 도메인(Member/BankCode) → PartnerRequest 매핑만 하고 실제 HTTP는 IniAmlPartnerClient.upsert()에 위임
  │     REGISTER(INS) ── EM04(이미 사용중인 ID)·02/04 ──▶ 같은 값으로 UPD 1회
  │     UPDATE(UPD)   ── EM05(수정 가능한 ID가 없음)·04 ──▶ 같은 값으로 INS 1회
  │     재시도도 실패하면 원래 에러를 던짐 / 그 외 코드·통신 실패는 재시도 없음
  ├─ 예외 → BusinessAuthWriteService.markFailed(businessAuthId)   [@Transactional] → 예외 재전파(재시도/DLX)
  └─ 성공 → BusinessAuthWriteService.markRegistrationSuccess(businessAuthId, memberId)   [@Transactional]
              businessAuth.markSuccess() + member.completeBusinessAuth() + memberCacheRefresher.refreshAfterCommit
```

| 항목 | 값 |
|---|---|
| `registrationStatus` 전이 | `PENDING`(row 생성 시 항상) ↔ `SUCCESS`/`FAIL`(guard 없이 자유 전이 — 이미 SUCCESS여도 계좌 정보가 바뀌면 다시 PENDING→재검증) |
| `userHash` | SHA-256(`yyyyMMdd + MID + 평문계좌번호 + X-API-KEY`), `IniAmlPartnerClient.buildUserHash` |
| 정상 응답 코드 | `SA01`(등록)·`SA02`(수정)·`00` |

**관련 컴포넌트**
- `IniAcctChkClient.queryResult` — STEP3 서버-서버 호출, authReqUrl 도메인 검증(SSRF 방지)
- `PlatformPartnerRegistrationEvent` / `OutboxEventType.PLATFORM_PARTNER_REGISTER`·`PLATFORM_PARTNER_UPDATE` — 파트너 등록/수정 outbox 이벤트
- `BusinessAuthWriteService.applyVerifiedPartner`/`markRegistrationSuccess`/`markFailed` — DB 쓰기 전용 트랜잭션 묶음
- `BusinessAuthService.processRegistration`/`processUpdate` — 커밋 이후 소비, 대상 소멸 시 스킵
- `PlatformPartnerClientService` — Member/BankCode → 이니시스 필드 매핑, INS/UPD 상호 재시도
- `IniAmlPartnerClient.upsert` — 실제 HTTP 호출 + Base64 인코딩 + userHash 생성(필드 길이는 호출 직전 `PartnerFieldRules`로 재검증)

---

## 3. 본인인증 재인증이 계좌 인증에 미치는 영향

```
IdentityVerificationService.verifyIdentity(member, identityVerificationId)   [트랜잭션 없음]
  (member = SecurityContext 회원 — DB 재조회 없음)
        │
        ▼
previousName/previousPhoneNumber 보관 → nameChanged 판단
        │
        ├─ nameChanged → member.resetBusinessAuthCompleted()   (detached 객체에 메모리상으로만)
        │     │          (임시 조치 기간엔 no-op — Member.resetBusinessAuthCompleted() 주석 참고)
        │     └─ 값이 실제로 true→false로 바뀐 경우만 businessAuthReset = true
        │
        └─ 실명 그대로, 전화번호만 바뀜 & BusinessAuthRepository.findByMemberIdAndDeletedFalse(...) 존재
              → partnerContactSyncRequired = true
        │
        ▼
┌─ IdentityVerificationService.applyVerifiedIdentity(...)  [@Transactional] ─┐
│   memberPort.updateVerificationInfo(member)                                │
│   businessAuthReset → memberPort.resetBusinessAuthCompleted()              │
│   partnerContactSyncRequired                                               │
│     → outboxEventPublisher.publish(PLATFORM_PARTNER_CONTACT_SYNC,          │
│                                    BusinessAuthPartnerContactSyncEvent)    │
└──────────────────────────────────────────────────────────────────────────┘
        │
        ▼  (커밋 후 CDC → RabbitMQ outboxEventQueue, 비동기)
RabbitMqManager.processByType → case PLATFORM_PARTNER_CONTACT_SYNC
        │
        ▼
BusinessAuthService.resyncPartnerContactInfo(memberId)
  memberPort/businessAuthPort로 재조회(둘 중 하나라도 없으면 로그만 남기고 반환)
        │
        ▼
PlatformPartnerClientService.updatePartner()   ← 최신 phoneNumber 반영
```

**관련 컴포넌트**
- `IdentityVerificationService.verifyIdentity` — 실명/전화번호 변경을 트랜잭션 밖에서 감지해 두 분기로 나눔
- `IdentityVerificationService.applyVerifiedIdentity` — 회원 벌크 UPDATE와 outbox 적재를 한 트랜잭션으로 반영
- `BusinessAuthPartnerContactSyncEvent` / `OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC` — 연락처만 재동기화하는 이벤트
- `BusinessAuthService.resyncPartnerContactInfo` — 커밋 후 비동기로 대상 재조회 후 `updatePartner` 재호출

---

## 4. 연동 테스트 전용 우회 (임시)

`BusinessAuthService.registerPartnerSkippingAccountVerificationForTest`가 acctchk STEP1~4만 건너뛰고 그 뒤(`BusinessAuthWriteService.applyVerifiedPartner` 이후)는 §2와 동일하게 탄다. 인증 없는 `SettlementTransferTestController`(`settlement.test-endpoint-enabled=true`일 때만 등록, 대상 회원 고정)가 호출하며, 세부 흐름은 `docs/SETTLEMENT_FLOW.md`에 있다.

---

## 매뉴얼만으로 아직 확정 못 하고 가정한 값

| 항목 | 현재 가정 | 확인 필요 |
|---|---|---|
| `iniAcctChk.mid` | AML 정보등록용 `iniAml.mid`와 별도로 발급받은 값으로 가정 | 같은 값인지 별도 발급인지 이니시스 기술지원 확인 필요 |
| `reqSvcCd` | `"02"`(실명조회) 고정 | 프론트엔드/앱이 STEP1을 구현할 때 이 값이 맞는지 재확인 필요 |

## 프로토콜 4단계와 이 백엔드의 담당 범위

| STEP | 방향 | 담당 |
|---|---|---|
| 1 | 프론트엔드/앱 → 이니시스: 계좌인증 요청(팝업) | 프론트엔드/앱 |
| 2 | 이니시스 → 프론트엔드/앱: 인증 결과(authReqUrl/txid) | 프론트엔드/앱 |
| 3 | 이 서버 → 이니시스: 결과조회 요청 | `IniAcctChkClient.queryResult` |
| 4 | 이니시스 → 이 서버: 결과조회 응답 | `IniAcctChkClient.queryResult` |

## 데이터 모델 — `business_auth`

| 컬럼 | 설명 |
|---|---|
| `id` | PK(IDENTITY) |
| `account_number` | AES-256-GCM 암호화 저장(`AccountNumberConverter`). API 응답은 앞 3자리만 노출 후 마스킹(`BusinessAuthSummary.maskAccountNumber`) |
| `bank_code` | `BankCode` enum |
| `partner_name` | 정산 파트너(상호)명, UTF-8 50byte 이하 |
| `deleted` | soft-delete 플래그 — 조회는 `findByMemberIdAndDeletedFalse`로 필터. 실제 행 삭제는 탈퇴 후처리 마지막(`deleteAllByMemberId`, hard delete) — 자세한 연쇄는 `docs/MEMBER_LINKED_TABLES.md` |
| `member_id` | `Member`와 JPA 연관관계 없음(양방향 순환참조 방지), FK 없음 |
| `registration_status` | `PENDING`/`SUCCESS`/`FAIL` — guard 없이 자유 전이(§2) |
| `create_date`, `update_date` | `BaseTime` |

예금주명(accountHolderName)은 이 테이블에 컬럼이 없다 — 항상 `Member.name`을 그대로 쓴다.

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `member/business/service/BusinessAuthService.java` | 오케스트레이션(제출 접수/확인/재동기화, outbox 소비 `processRegistration`/`processUpdate`, 연동 테스트 우회) |
| `member/business/service/BusinessAuthWriteService.java` | 계좌 인증 저장·outbox 적재, 파트너 호출 결과 반영 트랜잭션 |
| `member/business/controller/BusinessAuthController.java` (app) | `GET/POST/PATCH /business-auth`, `POST /business-auth/verification/confirm`(전역 `/api/v1` prefix 적용) |
| `member/business/port/BusinessAuthPort.java`, `member/business/adapter/BusinessAuthPersistenceAdapter.java` | out port·구현 |
| `member/business/repository/BusinessAuthRepository.java` | JPA — 존재 확인/조회/탈퇴 시 hard delete |
| `member/business/PartnerFieldRules.java` | 이니시스 정보등록 필드 길이(Base64 인코딩 후 기준)·허용 문자 규칙 |
| `member/business/port/AccountHolderCheckClient.java`, `PlatformPartnerClient.java`, `AccountVerificationStore.java` | 계좌인증/정보등록/대기세션 out port |
| `member/business/dto/BusinessAuthRequest.java`, `BusinessAuthSubmitResult.java`, `PendingAccountVerification.java`, `AccountVerificationConfirmRequest.java` | 요청/응답/대기세션 DTO |
| `member/dto/BusinessAuthSummary.java` | 계좌번호 마스킹 포함 조회 응답 |
| `member/domain/BusinessAuthRegistrationStatus.java` | `PENDING`/`SUCCESS`/`FAIL` |
| `payment/service/IniAcctChkClient.java` (infra) | STEP3/4 서버-서버 호출(authReqUrl SSRF 검증) |
| `config/payment/IniAcctChkConfig.java` (infra) | acctchk 도메인/MID 설정 |
| `payment/service/PlatformPartnerClientService.java` (infra) | Member/BankCode → 이니시스 필드 매핑, INS/UPD 상호 재시도, 탈퇴 표시(`markPartnerWithdrawn`) |
| `payment/service/IniAmlPartnerClient.java` (infra) | KG이니시스 AML "정보등록" 실제 HTTP 호출, Base64 인코딩·userHash 생성 |
| `config/payment/IniAmlConfig.java` (infra) | AML 도메인/MID/API KEY 설정(정보등록·지급요청 공용) |
| `payment/exception/IniAmlApiException.java`, `payment/exception/IniAcctChkApiException.java` | 각 클라이언트 전용 예외 |
| `payment/service/IniServiceAvailabilityGuard.java` (domain) | acctchk 임시 비활성화 가드 |
| `redis/service/AccountVerificationRedisService.java`, `redis/RedisLuaScript.java`(`getAndDeleteAccountVerificationSession`) (infra) | 대기 세션(mTxid) 저장/원자적 소비 |
| `member/domain/entity/Member.java` | `businessAuthCompleted`/`completeBusinessAuth`/`resetBusinessAuthCompleted`/`verifiedName`/`verifiedBirthDateYyyyMmDd` |
| `member/service/IdentityVerificationService.java` | `verifyIdentity` — 실명/전화번호 변경 감지, `applyVerifiedIdentity` — DB 반영 |
| `member/service/MemberCacheRefresher.java` | 계좌 인증 완료 시 회원 Redis 캐시 즉시 갱신(outbox 아님) |
| `member/repository/MemberRepository.java` | `updateVerificationInfo`/`resetBusinessAuthCompleted` 벌크 UPDATE |
| `event/event/PlatformPartnerRegistrationEvent.java`, `BusinessAuthPartnerContactSyncEvent.java`, `outbox/OutboxEventType.java`, `config/mq/RabbitMqManager.java` (infra) | 파트너 등록/수정/연락처 재동기화 이벤트 발행·소비 |
| `settlement/controller/SettlementTransferTestController.java` (app) | §4 연동 테스트 우회 진입점(`settlement.test-endpoint-enabled=true`) |
| `db/changelog/changes/015-add-business-auth-table.sql` 외 `032`/`033`/`034`/`035`/`037`/`038`/`062`/`069` | `business_auth` 테이블 변천사 |
| `db/changelog/changes/076-business-auth-completed-temp-true.sql`, `080-business-auth-completed-creator-only-default.sql` | `businessAuthCompleted` 임시 조치 마이그레이션 |

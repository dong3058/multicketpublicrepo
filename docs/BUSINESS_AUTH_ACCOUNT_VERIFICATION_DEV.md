# 계좌 인증(business-auth) — KG이니시스 계좌인증서비스(acctchk) 연동

> 파일 위치: `docs/BUSINESS_AUTH_ACCOUNT_VERIFICATION_DEV.md`
> 설계 배경(재인증 생략 조건, mTxid TTL, SSRF 방지, KG이니시스 임시 비활성화 조치 등)은 문서가 아니라
> `BusinessAuthService`/`BusinessAuthController`/`Member`/`IdentityVerificationService#verifyIdentity`/
> `IniAcctChkClient`/`IniAcctChkConfig`/`AccountVerificationRedisService`의 클래스·메서드 주석 참고.

creator가 정산 계좌를 등록/수정할 때(`BusinessAuthController`), 실제로 저장하고 정산 파트너를
등록하기 전에 계좌 실소유주가 맞는지를 KG이니시스 계좌인증서비스(acctchk)로 먼저 확인한다(매뉴얼:
[https://manual.inicis.com/sa/acctchk.html](https://manual.inicis.com/sa/acctchk.html)). 이 백엔드가 담당하는 범위는 매뉴얼 4단계 프로세스 중
STEP3(결과조회 요청)/STEP4(결과조회 응답)뿐이고, STEP1(계좌인증 요청 팝업)/STEP2(팝업 인증 진행·결과
수신)는 프론트엔드/앱이 자체적으로 처리한다. `docs/SETTLEMENT_FLOW.md`의 "파트너(정산 대상) 등록
절차" 절이 이 흐름이 정산 파트너 등록("정보등록")과 어떻게 이어지는지의 큰 그림이다.

**임시 조치 중** — `BusinessAuthController#submit`/`#update`/`#confirmVerification` 3개
엔드포인트는 `IniServiceAvailabilityGuard`로 컨트롤러 진입 즉시 503을 반환하도록 막혀 있다(KG이니시스
계약/심사 사정, task.md "KG이니시스 API 임시 비활성화" 항목). `getMine`(조회)은 막지 않았다. 이 기간
동안 `Member.businessAuthCompleted`가 신규/기존 creator 전부 `true`로 고정되고
`resetBusinessAuthCompleted()`가 no-op인 이유는 `Member.java`의 해당 필드/메서드 주석 참고 —
가용성을 우선한 의도적 트레이드오프이며, KG이니시스 API가 다시 열리면 되돌려야 할 지점도 그 주석에
남아 있다(자세한 내용은 `TODO.md`의 같은 제목 항목도 참고).

## 1. 신규 제출(POST) / 수정(PATCH) — mTxid 발급

```
POST /api/v1/business-auth  { accountNumber, bankCode, partnerName }
        │
        ▼
IniServiceAvailabilityGuard.assertAvailable()   ← 임시 조치 기간엔 여기서 항상 503
        │
        ▼
BusinessAuthService.initiateSubmit(request)
        │
        ▼
requireCurrentCreator() / validatePartnerName(partnerName)
  └─ 파트너명 50바이트(UTF-8) 초과 → IllegalArgumentException(400)
        │
        ▼
businessAuthRepository.existsByMemberId(member)
  └─ 이미 등록됨 → RuntimeException("PATCH를 이용해주세요")
        │
        ▼
PartnerFieldRules.validate(실명, 계좌번호, 휴대전화(숫자만), 이메일, 생년월일)   ← 이니시스 정보등록 필드 규칙
  └─ Base64 인코딩 후 길이 초과(대표자명 30·예금주명 50·계좌 20·휴대전화 20·이메일 60byte),
     예금주명 허용 문자 위반, 계좌·휴대전화 숫자 외 문자, 생년월일 yyyyMMdd 아님 → IllegalArgumentException(400)
        │
        ▼
initiate(member, request, isUpdate=false)
  requireVerifiedName()/requireBirthDate() 없으면 → RuntimeException("본인인증을 먼저 완료")
        │
        ▼
AccountVerificationRedisService.save(mTxid, PendingAccountVerification)   TTL 10분
        │
        ▼
BusinessAuthSubmitResult.verificationRequired(mTxid)


PATCH /api/v1/business-auth  { accountNumber, bankCode, partnerName }
        │
        ▼
IniServiceAvailabilityGuard.assertAvailable()
        │
        ▼
BusinessAuthService.initiateUpdate(request)
        │
        ▼
nameChangedSinceLastAuth = !member.getBusinessAuthCompleted()
accountInfoUnchanged = !nameChangedSinceLastAuth
    && accountNumber/bankCode가 기존 BusinessAuth와 동일
        │
        ├─ accountInfoUnchanged=true
        │     → BusinessAuth.update()+updatePartnerName() 즉시 반영
        │       + member.completeBusinessAuth() + MEMBER_UPDATE outbox 발행
        │     → BusinessAuthSubmitResult.completed(summary)
        │
        └─ accountInfoUnchanged=false
              → initiate(member, request, isUpdate=true)
              → BusinessAuthSubmitResult.verificationRequired(mTxid)
```

**관련 컴포넌트**

- `BusinessAuthService.initiateSubmit`/`initiateUpdate` — 제출 접수, 재인증 필요 여부 판단
- `IniServiceAvailabilityGuard` — KG이니시스 임시 비활성화 가드(현재 3개 엔드포인트 전부 503)
- `AccountVerificationRedisService` — 대기 세션(mTxid) 저장/조회, TTL 10분(`TicketOrderCacheService`의 구매 세션 패턴을 모방)
- `PendingAccountVerification` — 대기 세션에 담기는 값(계좌/은행코드/파트너명/실명/생년월일/isUpdate)

---

## 2. 확인(STEP3/4 결과조회) — 계좌 인증 저장 + 파트너 등록/수정 outbox 위임

```
POST /api/v1/business-auth/verification/confirm  { mTxid, authReqUrl, txid }
        │
        ▼
IniServiceAvailabilityGuard.assertAvailable()
        │
        ▼
BusinessAuthService.confirmVerification(mTxid, authReqUrl, txid)   [메서드 자체엔 트랜잭션 없음]
        │
        ▼
AccountVerificationRedisService.getAndDelete(mTxid)   ← 원자적 GET+DEL
  └─ 없음(만료/중복) → CompletionResult.EXPIRED_OR_DUPLICATE
        │
        ▼
pending.memberId() != 현재 로그인 회원
  └─ 불일치 → CompletionResult.FAILED
        │
        ▼
IniAcctChkClient.queryResult(authReqUrl, txid)   ← STEP3(서버-서버 HTTPS POST)
  └─ isSuccess()==false(resultCode != "0000") → CompletionResult.FAILED
        │
        ▼
BusinessAuthWriteService.applyVerifiedPartner(memberId, pending)   [@Transactional]
        │
        ▼
CompletionResult.SUCCESS → BusinessAuthController가 businessAuthService.getMine() 응답 반환
        │
        ▼  (커밋 → CDC → RabbitMQ outboxEventQueue, OUTBOX_CDC_FLOW_DEV.md 참고)
RabbitMqManager.processByType → case PLATFORM_PARTNER_REGISTER / PLATFORM_PARTNER_UPDATE
        │
        ▼
BusinessAuthService.processRegistration / processUpdate → processPartnerCall   [메서드 자체엔 트랜잭션 없음]
        │
        ▼
businessAuthRepository.findById / memberAdvanceRepository.findById
  └─ 삭제됐거나 없음 → 로그만 남기고 스킵
        │
        ▼
try: PlatformPartnerClientService.registerPartnerIfAbsent() / updatePartner()   ← 이니시스 AML
  │    REGISTER: INS ── EM04(이미 사용중인 ID)·02/04 ──▶ 같은 값으로 UPD 1회
  │    UPDATE:   UPD ── EM05(수정 가능한 ID가 없음)·04 ──▶ 같은 값으로 INS 1회
  │    재시도도 실패하면 원래 에러를 던짐 / 01·03·05·통신 실패는 재시도 없음
  ├─ 예외 → BusinessAuthWriteService.markFailed(businessAuthId)   [@Transactional] → 예외 재전파(재시도/DLQ)
  └─ 성공 → BusinessAuthWriteService.markRegistrationSuccess(businessAuthId, memberId)   [@Transactional]
```

**관련 컴포넌트**

- `IniAcctChkClient.queryResult` — STEP3 서버-서버 호출, authReqUrl이 이니시스 도메인인지 검증(SSRF 방지)
- `PlatformPartnerRegistrationEvent` / `OutboxEventType.PLATFORM_PARTNER_REGISTER`·`PLATFORM_PARTNER_UPDATE` — 파트너 등록/수정 outbox 이벤트
- `BusinessAuthService.processRegistration`/`processUpdate` — 커밋 이후 이니시스 파트너 등록/수정 호출
- `BusinessAuthWriteService` — 계좌 인증 저장·outbox 적재, 파트너 등록 결과(SUCCESS/FAIL) 반영
- `PlatformPartnerClientService.registerPartnerIfAbsent`/`updatePartner` — KG이니시스 AML "정보등록" 호출(호출 직전 `PartnerFieldRules`로 다시 검사, 휴대전화는 숫자만 전송. INS가 EM04(이미 사용중인 ID)·02/04로 거절되면 UPD로, UPD가 EM05(수정 가능한 ID가 없음)·04로 거절되면 INS로 한 번 재시도. 정상 코드는 SA01 등록·SA02 수정)
- `PartnerFieldRules` — 이니시스 정보등록 필드 길이(Base64 인코딩 후 기준, 생년월일만 평문 8자리)·허용 문자 규칙
- `IniAcctChkConfig` — acctchk 도메인/MID 설정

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
│   MemberAdvanceRepository.updateVerificationInfo(member)                   │
│   businessAuthReset → MemberAdvanceRepository.resetBusinessAuthCompleted() │
│   partnerContactSyncRequired                                               │
│     → OutboxEventPublisher.publish(PLATFORM_PARTNER_CONTACT_SYNC,          │
│                                    BusinessAuthPartnerContactSyncEvent)    │
└────────────────────────────────────────────────────────────────────────────┘
        │
        ▼  (커밋 후 CDC → RabbitMQ outboxEventQueue, 비동기)
RabbitMqManager.processByType
        │
        ▼
BusinessAuthService.resyncPartnerContactInfo(memberId)
  Member/BusinessAuth를 다시 조회(둘 중 하나라도 없으면 로그만 남기고 반환)
        │
        ▼
PlatformPartnerClientService.updatePartner()   ← 최신 phoneNumber 반영
```

**관련 컴포넌트**

- `IdentityVerificationService.verifyIdentity` — 개인 본인인증 재시도 시 실명/전화번호 변경을 트랜잭션 밖에서 감지해 위 두 분기로 나눔
- `IdentityVerificationService.applyVerifiedIdentity` — 회원 벌크 UPDATE와 outbox 적재를 한 트랜잭션으로 반영
- `BusinessAuthPartnerContactSyncEvent` / `OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC` — 전화번호만 바뀐 경우의 파트너 연락처 재동기화 이벤트
- `BusinessAuthService.resyncPartnerContactInfo` — 커밋 후 비동기로 대상 재조회 후 `updatePartner` 재호출

---

## 프로토콜 4단계와 이 백엔드의 담당 범위


| STEP | 방향                                     | 담당                             |
| ---- | -------------------------------------- | ------------------------------ |
| 1    | 프론트엔드/앱 → 이니시스: 계좌인증 요청(팝업)            | 프론트엔드/앱                        |
| 2    | 이니시스 → 프론트엔드/앱: 인증 결과(authReqUrl/txid) | 프론트엔드/앱                        |
| 3    | 이 서버 → 이니시스: 결과조회 요청                   | `IniAcctChkClient.queryResult` |
| 4    | 이니시스 → 이 서버: 결과조회 응답                   | `IniAcctChkClient.queryResult` |


---

## 관련 파일 목록


| 파일                                                                                                                                                           | 역할                                                                                  |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------- |
| `member/business/service/BusinessAuthService.java`                                                                                                           | 오케스트레이션(제출 접수/확인/재동기화, 파트너 등록/수정 outbox 소비 `processRegistration`/`processUpdate`)   |
| `member/business/service/BusinessAuthWriteService.java`                                                                                                      | 계좌 인증 저장·outbox 적재, 파트너 호출 결과 반영 트랜잭션                                               |
| `member/business/controller/BusinessAuthController.java`                                                                                                     | `GET/POST/PATCH /api/v1/business-auth`, `POST /api/v1/business-auth/verification/confirm` |
| `member/business/repository/BusinessAuthRepository.java`                                                                                                     | `BusinessAuth` 조회                                                                   |
| `member/business/dto/BusinessAuthRequest.java`, `BusinessAuthSubmitResult.java`, `PendingAccountVerification.java`, `AccountVerificationConfirmRequest.java` | 요청/응답/대기세션 DTO                                                                      |
| `payment/service/IniAcctChkClient.java`                                                                                                                      | STEP3/4 서버-서버 호출(authReqUrl 검증 포함)                                                  |
| `config/IniAcctChkConfig.java`                                                                                                                               | acctchk 도메인/MID 설정                                                                  |
| `redis/AccountVerificationRedisService.java`, `redis/RedisLuaScript.java`(`getAndDeleteAccountVerificationSession`)                                          | 대기 세션(mTxid) 저장/원자적 소비                                                              |
| `payment/service/PlatformPartnerClientService.java`                                                                                                          | KG이니시스 AML "정보등록" 호출(신규/수정)                                                         |
| `payment/service/IniServiceAvailabilityGuard.java`                                                                                                           | KG이니시스 임시 비활성화 가드                                                                   |
| `member/domain/entity/Member.java`                                                                                                                           | `businessAuthCompleted`/`resetBusinessAuthCompleted`                                |
| `member/service/IdentityVerificationService.java`                                                                                                            | `verifyIdentity` — 실명/전화번호 변경 감지, `applyVerifiedIdentity` — DB 반영                   |
| `member/repository/MemberRepository.java`                                                                                                                    | `updateVerificationInfo`/`resetBusinessAuthCompleted` 벌크 UPDATE                     |
| `event/event/BusinessAuthPartnerContactSyncEvent.java`, `outbox/OutboxEventType.java`, `config/RabbitMqManager.java`                                         | 파트너 연락처 재동기화 이벤트 발행/소비                                                              |



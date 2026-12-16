# 트랜잭션 경계 점검 보고서

task.md 1번 항목 — 트랜잭션이 걸린 서비스 로직 중, 트랜잭션이 필요 없는 로직(검증, 외부 API 호출, Redis/메일 등 롤백 불가능한 부수효과)이 경계 안에 섞여 있는 케이스를 정리한다. 각 항목의 **상태** 열에 이 브랜치(`feat/transactionOptimization`)에서 수정했는지 표시한다.

상태 표기: ✅ 수정 완료 / 🟨 부분 수정 / ⬜ 미수정

## 1. 외부 HTTP API가 트랜잭션 안에서 호출됨 (심각)

외부 응답을 기다리는 동안 DB 커넥션을 점유한다. PortOne/이니시스 지연 시 커넥션 풀 고갈 위험이 있고, 외부 호출 성공 후 커밋 실패 시 외부 시스템과 DB가 불일치한다.

| 상태 | 유스케이스 | 위치 | 트랜잭션 안의 외부 호출 | 비고 |
|---|---|---|---|---|
| ✅ | 본인인증 / 이메일 찾기 | `member/service/MemberService.java` `checkAuth` | PortOne `identity-verifications` 조회 | **수정:** `IdentityVerificationService`로 분리. `checkAuth`·`verifyIdentity`·`findEmailByIdentity`는 트랜잭션 없음. 회원 재조회(`findById`)를 없애고 SecurityContext 회원을 그대로 사용, DB 쓰기(벌크 UPDATE + outbox 적재)만 `applyVerifiedIdentity` 트랜잭션 하나로 묶음 |
| ✅ | 앱 소셜 로그인 | `member/service/SocialAuthService.java` `login` | 구글/애플 토큰 교환, 구글/카카오/네이버 userinfo, 애플 JWKS 검증 | **수정:** `login`은 트랜잭션 없음. provider 검증 후 DB 구간(회원 식별·생성·복구 + 로그인 기록)만 새 빈 `SocialLoginMemberService.resolveAndRecordLogin` 트랜잭션으로 처리, JWT 발급·Redis 세션 캐싱은 커밋 후 실행. 로그인 기록 갱신도 재조회 없이 도메인 메서드로 반영 |
| ✅ | 계좌인증 완료 | `member/business/service/BusinessAuthService.java` `confirmVerification` / `processRegistration` / `processUpdate` | 이니시스 STEP3/4 결과조회, 이니시스 AML 파트너 upsert(`registerPartnerIfAbsent`/`updatePartner`) | **수정:** `confirmVerification`·`processRegistration`·`processUpdate`·`resyncPartnerContactInfo`의 메서드 트랜잭션을 모두 제거. STEP3/4 결과조회와 파트너 호출은 트랜잭션 밖에서 하고, DB 쓰기만 새 빈 `BusinessAuthWriteService`(`applyVerifiedPartner` 저장+outbox 적재 / `markRegistrationSuccess` / `markFailed`)의 짧은 트랜잭션으로 처리. 파트너 등록/수정은 `PLATFORM_PARTNER_REGISTER`/`UPDATE` outbox로 위임(upsert라 관리자 재실행도 허용). `BusinessAuthService`의 `@Lazy self` 주입 제거 |
| ✅ | 소비자 결제 취소 | `payment/service/PaymentService.java` `cancelPayment` | PortOne `getPayment`, PortOne 취소 | **수정:** 메서드 `@Transactional` 제거. DB 없이 판단 가능한 검증(서킷브레이커, SecurityContext 회원) 선실행 → 조회 검증(`getOrderStatus`/`assertCancellable`, readOnly) → 캐시 소비 → PortOne(트랜잭션 밖) → DB 쓰기는 `confirmCancel` 트랜잭션 하나. 확인~확정 사이 동시 변경은 `@DistributedLock` + FSM 전이 검증이 막음 |
| ✅ | 관리자 환불 | `payment/service/PaymentService.java` `adminCancelPayment` | PortOne `getPayment`, PortOne 취소 | **수정:** 소비자 취소와 같은 경계. 주문은 `findByIdWithMember`로 회원까지 함께 조회(트랜잭션 밖 LAZY 접근 방지), `validateForCancel`은 readOnly |
| ✅ | 현금영수증 조회 | `payment/service/PaymentService.java` `getCashReceiptUrl` | PortOne `getPayment` | **수정:** 메서드 트랜잭션 제거. 소유권 `exists` 조회만 리포지토리 기본 readOnly 트랜잭션으로 실행 |
| ✅ | 정산 지급요청(관리자) | `settlement/SettlementAdminService.java` `requestPgTransfer` → `settlement/SettlementTransferService.java` `transfer` | 이니시스 지급요청(`createManualTransfer`) | **수정:** 두 메서드 모두 트랜잭션 제거. 이니시스 호출 후 결과 반영만 새 빈 `SettlementTransferResultService`(`markSuccess` 트랜잭션 / `markFailed` REQUIRES_NEW)에서 처리, self 주입 제거. 이중 지급은 같은 정산 id 기반 requestId의 이니시스 중복 접수(EH06)→성공 변환으로 방지, `markSuccess`는 이미 SUCCESS면 스킵 |
| ⬜ | PENDING 주문 정리 배치 | `payment/batch/PendingOrderBatchConfig.java:173` chunk(100) → `payment/pending/PendingOrderCancellationService` | 주문마다 PortOne 관리자 취소 | 서비스 자체엔 트랜잭션이 없지만 Spring Batch chunk 트랜잭션 안에서 프로세서가 실행됨 — 커넥션 하나로 PortOne 호출 최대 100회. `batchFailIfPending`의 `@Transactional`도 chunk 트랜잭션에 합류하므로 Writer 주석("Processor 내 @Transactional에서 완료됨")은 사실과 다름 |
| ⬜ | 정산 row 생성 배치 | `settlement/SettlementCreationService.java:59` | `SettlementDateCalculator` → `HolidayApiClient`(공공데이터포털) | 월 단위 메모리 캐시가 있어 첫 호출만 해당 — 영향 낮음 |

## 2. Redis 쓰기/삭제가 커밋 전에 실행됨

Redis는 롤백되지 않고, 커밋 전에 다른 요청이 옛 값을 다시 캐싱할 수 있다.

| 상태 | 유스케이스 | 위치 | 문제 |
|---|---|---|---|
| ✅ | 회원 상태 변경(관리자) | `admin/service/AdminService.java:162` `changeMemberStatus` | `evictMemberInfo` 후 커밋 전 사이에 `JwtAuthFilter`가 옛 상태를 재캐싱 가능 → BANNED 처리가 캐시 TTL 동안 무시될 수 있음. **수정:** `evictMemberInfo` 직접 호출 대신 `MEMBER_UPDATE` outbox 적재 → 커밋 후 `MemberCacheService.refreshCache`가 커밋된 상태로 캐시 갱신 |
| ✅ | 문의 처리(가입 승인/반려) | `inquiry/InquiryService.java` `handleComplete` / `handleReject` | 위와 동일한 `evictMemberInfo` 경합. **수정:** 승인·반려 모두 `MEMBER_UPDATE` outbox로 전환. 반려로 회원이 하드 삭제된 경우 `refreshCache`가 캐시를 지움 |
| ✅ | 공지 등록/수정/삭제 | `notice/NoticeService.java:60` / `:95` / `:130` | 점검공지(MAINTENANCE) 무효화는 outbox를 쓰는데 긴급공지 `evictUrgentNotice`만 트랜잭션 안 직접 삭제 — 같은 메서드 안에서 방식 불일치. **수정:** 긴급공지 무효화도 `URGENT_NOTICE_CACHE_EVICT` outbox로 전환(점검공지와 같은 방식) |
| ✅ | 검색어 갱신 | `admin/service/AdminService.java` `updateSearchKeyword` | `redisKeywordService.bulkSyncKeywords`가 커밋 전 실행 — 커밋 실패 시 Redis만 반영됨. **수정:** 검색어 저장소를 Redis에서 L1(Caffeine) `SearchKeywordCacheService`로 교체하고, 관리자 수정은 `SearchKeywordChangedEvent`를 `AFTER_COMMIT`으로 받아 캐시를 비움. OVERSEA는 상위 3개국 + etc를 캐시 로드 시 계산 |
| ✅ | 공연 등록/수정/삭제 | `performance/service/PerformanceRegisterService.java:43` `register`, `performance/service/PerformanceUpdateService.java:81` `update`, `:127` `deletePerformance` | `autoCompleteRedisService.upsert/remove`가 커밋 전 실행 — 롤백돼도 자동완성에 남음. **수정:** `PERFORMANCE_AUTOCOMPLETE_SYNC` outbox로 전환 — 소비 시 `PerformanceAutoCompleteSyncService`가 커밋된 공연 상태로 upsert/remove |
| ✅ | 회원가입 / 이메일 변경 / 동결 해제 | `member/service/MemberService.java:118` `create`, `:216` `changeEmail`, `mail/service/MailService.java:44` `unFrozenUser` | 인증 플래그 소비 후 insert 등이 실패하면 재인증 필요. 순서상 의미는 맞지만 트랜잭션 시작 전으로 빼도 동일. **수정:** 공통 `@EmailVerified`(`EmailVerifiedAop`, HIGHEST_PRECEDENCE)로 이메일 인증 확인을 트랜잭션 시작 전에 처리 |



## 3. 메일 발송이 커밋 전에 실행됨

| 상태 | 유스케이스 | 위치 | 문제 |
|---|---|---|---|
| ✅ | 비밀번호 재설정 | `member/service/MemberService.java` `resetPassword` | **수정:** 임시 비밀번호 해시 저장은 기존 트랜잭션 그대로 두고, 메일은 `PasswordResetMailRequestedEvent`(Spring 애플리케이션 이벤트)로 발행해 `MailEventListener`가 `@TransactionalEventListener(AFTER_COMMIT)` + `@Async("asyncSendThread")`로 커밋 이후 별도 스레드에서 보낸다. 롤백되면 메일이 나가지 않는다. outbox가 아니라 메모리 이벤트라 임시 비밀번호 원문이 DB/MQ에 남지 않는 대신, 커밋 직후 리스너 실행 전에 앱이 죽으면 메일이 유실된다(사용자가 다시 요청) |

## 4. CPU 작업 / 순수 검증이 트랜잭션 안에 있음 (경미)

| 상태 | 유스케이스 | 위치 | 문제 |
|---|---|---|---|
| ⬜ | 회원가입 / 비밀번호 재설정 | `member/service/MemberService.java` `create`, `resetPassword` | BCrypt `passwordEncoder.encode`(~100ms)가 커넥션 점유 중 실행 — 트랜잭션 전에 계산 가능 |
| ⬜ | 티켓 예매 | `ticket/service/TicketOrderTransactionService.java:62` `createOrderAndDeduct` | `decreaseAmountLeft`로 인기 회차 ticket_date 행 잠금을 먼저 잡은 뒤 예매자 정보 공란 검증(`applyBuyerInfo`)·할인 유효성 검증 수행. 롤백되므로 정합성 문제는 없지만 핫 로우 잠금 시간이 늘어남 — 요청값 검증과 할인 조회를 차감 이전으로 이동 권장 |
| ⬜ | 문의 처리 | `inquiry/InquiryService.java:123` `updateInquiry` | memberEvent/rejectReason null 검사가 상태 전이 *이후* 실행 — 요청값만 보는 검증이라 맨 앞으로 이동 가능 |
| ⬜ | 검색어 갱신 / 공지 / 공연 등록 | `AdminService.updateSearchKeyword`(enum 검증), `NoticeService.validateTypeSpecificFields`, `PerformanceRegisterService.validateStartDate` | 엔티티 없이 판단 가능한 검증이 트랜잭션 안에 있음 |
| 🟨 | 결제 취소 검증 | `payment/service/PaymentTransactionService.java` `validateForCancel`, `assertCancellable`, `calculateExpectedCancelAmount`, `getOrderStatus` | 조회/검증만 하는데 `readOnly`가 아닌 쓰기 트랜잭션. **부분 수정:** `validateForCancel`·`assertCancellable`·`getOrderStatus`는 readOnly로 변경, `calculateExpectedCancelAmount`는 아직 쓰기 트랜잭션 |
| ⬜ | 창작자 기능 전반 | `creator/CreatorService.java:46` | 클래스 레벨 `@Transactional`(쓰기) — `register`/`update`가 등록 후 `fetchDetail` 조회까지 같은 쓰기 트랜잭션, 하위 서비스의 Redis upsert도 바깥 커밋 전에 실행됨 |
| ⬜ | 해외공연 조회 | `performance/overseas/service/OverseaPerformanceService.java:15` | 조회 전용인데 클래스 레벨 쓰기 트랜잭션 |

## 5. 참고 — 문제없음 확인

- `PaymentService.confirm`, `PaymentWebhookService`, `InboxEventService.retry` — 의도적으로 트랜잭션을 걸지 않고 짧은 트랜잭션 메서드만 호출. 1번 항목 수정 시 기준 패턴으로 활용 가능.
- `BannerService.delete`, `PerformanceUpdateService.deletePerformance`의 S3 삭제 — 실제 R2 API 호출이 아니라 DB 소프트 삭제라 문제없음.
- `RabbitMqManager` 컨슈머 — 트랜잭션 없음.

## 우선순위 제안 (남은 항목)

완료: 계좌인증(`confirmVerification`·파트너 등록 outbox), 정산 지급요청, 앱 소셜 로그인, 비밀번호 재설정 메일(AFTER_COMMIT 이벤트 리스너), PortOne 취소·조회 3곳(`cancelPayment`/`adminCancelPayment`/`getCashReceiptUrl`), 본인인증 `checkAuth`, 커밋 전 Redis 쓰기 outbox 전환(회원 캐시·긴급공지·자동완성), 검색어 L1 캐시 전환, 이메일 인증 공통화(`@EmailVerified`).

1. PENDING 정리 배치 chunk 트랜잭션 — 커넥션 하나로 PortOne 호출 최대 100회
2. 4절 경미 항목(BCrypt, 예매 검증 순서, 클래스 레벨 쓰기 트랜잭션 등)

## 수정 내역 요약 (이 브랜치)

| 대상 | 새로 생긴 구성요소 | 문서 |
|---|---|---|
| 본인인증 | `IdentityVerificationService`, `MemberRepository.updateVerificationInfo`/`resetBusinessAuthCompleted`(벌크 UPDATE) | `docs/LOGIN_FLOW_DEV.md` §10, `docs/BUSINESS_AUTH_ACCOUNT_VERIFICATION_DEV.md` §3 |
| 앱 소셜 로그인 | `SocialLoginMemberService` | `docs/LOGIN_FLOW_DEV.md` §4 |
| 소비자 취소 / 관리자 환불 / 현금영수증 | 없음(기존 메서드 경계 조정, `findByIdWithMember` 재사용) | `docs/TICKET_PURCHASE_FLOW_DEV.md` §3, §3-2 |
| 계좌인증 | `BusinessAuthWriteService` | `docs/BUSINESS_AUTH_ACCOUNT_VERIFICATION_DEV.md` §2, `docs/OUTBOX_CDC_FLOW_DEV.md` |
| 정산 지급요청 | `SettlementTransferResultService`, `SettlementRepository.findByIdWithCreator` | `docs/SETTLEMENT_FLOW.md` |

테스트는 컴파일만 확인했고 실행하지 않았다. 확인 필요 사항: 본인인증 벌크 UPDATE에서 `phoneNumber`의 `PhoneNumberConverter`(암호화)가 JPQL SET 파라미터에도 적용되는지 실제 DB 테스트로 검증할 것.

남은 `@Lazy self` 주입: `IdentityVerificationService`(applyVerifiedIdentity) — 별도 빈 분리 방식으로 통일 여부 미결정.

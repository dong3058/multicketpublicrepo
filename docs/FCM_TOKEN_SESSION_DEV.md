# FCM 토큰 세션 연동 (개발자용)

> 파일 위치: `docs/FCM_TOKEN_SESSION_DEV.md`
> 관련 코드: `com.yeogong.demo.fcm.*`, `com.yeogong.demo.redis.*`(세션)
> 로그인/로그아웃/refresh 세션 자체의 흐름은 [`LOGIN_FLOW_DEV.md`](./LOGIN_FLOW_DEV.md) 참고 — 이 문서는
> 그 위에 얹힌 FCM 토큰 귀속만 다룬다. 알림 발송(FCM 전송) 자체는
> [`ALARM_HISTORY_FLOW_DEV.md`](./ALARM_HISTORY_FLOW_DEV.md) §3 참고 — 겹치는 부분은 중복 설명하지 않는다.
> 설계 이유는 `RedisUserInfoService.attachFcmToken`/`detachFcmToken`/`getFcmSendTargets`,
> `RedisLuaScript`, `FcmRepositoryAdvance.recordAcquisition`의 클래스·메서드 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| "이 FCM 토큰이 지금 누구 것인가"의 정답 | Redis만 — DB `fcm_token`은 (재)등록·소유권 이전 시각만 남기는 순수 장부 |
| 세션 리스트 키 | `member-refresh-sessions-{memberId}` — FIFO, 최대 `MemberAuthStore.MAX_LOGIN_SESSIONS`(3)개 |
| 세션 원소 | `SessionEntry{refreshToken, fcmToken, platform}` JSON(로그인 직후 `fcmToken`/`platform`은 `null`) |
| 소유권 역인덱스 | `fcm-token-owner-{token}` → memberId, TTL 30일(`RedisUserInfoService.LOGIN_SESSION_TTL_SECONDS`) |
| 기기 구분 | OS가 아니라 refresh 토큰 자체 — 같은 OS라도 다른 기기 로그인이면 별도 세션 |
| 플랫폼 판별 | 클라이언트 자기신고 아님 — `DeviceTypeResolver`(User-Agent) → `FcmPlatform.from(DeviceType)` |

## 1. FCM 토큰 (재)등록 — 소유권 이전

```
POST /api/v1/fcm/token
  웹: refresh_token 쿠키 / 앱: body { token, refreshToken }
        │
        ▼
FcmController.saveToken
  deviceType = deviceTypeResolver.resolve(request)
        │
        ▼
FcmService.saveFcmToken(token, refreshToken, deviceType)
  member = memberService.securityMemberRead()
        │
        ▼
RedisUserInfoService.attachFcmToken(memberId, refreshToken, token, FcmPlatform.from(deviceType))
        │
        ▼
┌─ RedisLuaScript.attachFcmToken (원자 실행) ────────────────────────────────┐
│ 1. previousOwnerId = GET fcm-token-owner-{token}                          │
│ 2. previousOwnerId 있으면 → 그 세션 원소에서 fcmToken/platform만 null로 리셋 │
│    (로그인 상태는 유지, 같은 회원의 다른 세션이어도 동일 규칙)                 │
│ 3. 이번 세션(memberId의 세션 리스트에서 refreshToken 일치 원소)에            │
│    fcmToken/platform 기입 — 못 찾으면(sessionFound=false) 아무 것도 안 바꿈 │
│ 4. sessionFound일 때만 SET fcm-token-owner-{token}=memberId EX 30일        │
└─────────────────────────────────────────────────────────────────────────┘
        │
        ├─ sessionFound=false → FcmService: log.warn만 남기고 종료(200)
        └─ sessionFound=true  → FcmRepositoryAdvance.recordAcquisition(token, ownershipTransferred)
                                    (fcm_token upsert — §데이터 모델)
```

| 결정 | 내용 |
|---|---|
| sessionFound=false를 에러로 만들지 않음 | access는 살아있는데 refresh 세션이 이미 없어진 드문 경우 — 클라이언트는 다음 재로그인/재발급 때 자연히 재등록 |
| read-then-write 경쟁 제거 | 역인덱스 조회·이전 세션 정리·현재 세션 갱신·역인덱스 갱신 네 단계를 Lua 하나로 원자 실행 |

**관련 컴포넌트**
- `FcmController.saveToken` — 웹은 쿠키, 앱은 body에서 refreshToken 추출
- `RedisUserInfoService.attachFcmToken` — 소유권 이전 진입점
- `RedisLuaScript.attachFcmToken` — 위 4단계를 원자 실행하는 Lua 스크립트
- `FcmRepositoryAdvance.recordAcquisition` — `fcm_token`(순수 장부) upsert

## 2. FCM 토큰 자동 정리 — 세션 종료 시점

세션 원소 자체에 fcm 토큰이 함께 저장되므로, 세션을 지우는 모든 경로가 fcm 토큰도 함께 정리한다(별도
`FcmService` 호출 없음). 역인덱스는 **그 인덱스가 여전히 같은 회원을 가리킬 때만** 지운다(이미 다른
소유자로 넘어갔다면 그 소유자 쪽 정리를 덮어쓰지 않기 위함).

```
POST /api/v1/member/logout (웹: 쿠키 / 앱: body refreshToken)
        │
        ▼
CustomLogOutHandler.onLogoutSuccess
        │
        ▼
RedisUserInfoService.logOutSession(memberId, refreshToken)
  LRANGE로 일치 원소 찾아 LREM
        │
        ├─ 그 원소에 fcmToken 있음 → clearOwnerIndexIfOwnedBy(fcmToken, memberId)
        └─ 못 찾음(이미 로그아웃/밀림/만료 정리됨) → false 반환, 그대로 종료
```

| 트리거 | 호출 경로 | fcm 정리 메커니즘 |
|---|---|---|
| 세션 밀림(4번째 이상 로그인) | `RedisUserInfoService.setLoginUserInfo` → `RedisLuaScript.setLoginUserInfo`의 `LTRIM` | 밀려나는 원소에 fcmToken 있으면 같은 Lua 안에서 소유자 일치 시 역인덱스 삭제 |
| 조회 시점 만료 세션 정리 | `purgeExpiredSessions`(로그인/`isActiveSession`/`getFcmSendTargets`가 호출) | JWT 만료·파싱 실패 원소를 `LREM`, 붙어있던 fcmToken은 `clearOwnerIndexIfOwnedBy` |
| 전체 기기 로그아웃 — 회원 탈퇴(`MEMBER_DELETE` 이벤트) | `RabbitMqManager.processMemberEvent` → `logOutAllDevices` | `RedisLuaScript.logOutAllDevices`가 세션 리스트·회원 캐시 삭제 전에 역인덱스를 소유자 일치 시 함께 삭제 |
| 전체 기기 로그아웃 — 계정 동결 | `MemberAdvanceRepository.freezeMemberByEmail` → `logOutAllDevices` | 위와 동일 |
| 전체 기기 로그아웃 — 비밀번호 변경/재설정 | `MemberService.changePassword`/`resetPassword` → `logOutAllDevices` | 위와 동일 |

**관련 컴포넌트**
- `CustomLogOutHandler` — 현재 기기 세션 하나만 종료(다른 기기 로그인 상태는 유지)
- `RedisUserInfoService.logOutSession`/`logOutAllDevices` — fcm 정리를 포함한 세션 삭제 진입점
- `RedisLuaScript.setLoginUserInfo`/`logOutAllDevices` — 역인덱스 조건부 삭제를 포함한 원자 스크립트

## 3. FCM 토큰 유효성 확인 — `GET /api/v1/fcm/token/valid`

```
GET /api/v1/fcm/token/valid?token=
        │
        ▼
FcmController.checkTokenValidity (security = {})
        │
        ▼
FcmService.isFcmTokenValid(token) → RedisUserInfoService.isFcmTokenValid(token)
        │
        ▼
EXISTS fcm-token-owner-{token}   ← 존재 여부가 곧 "유효하다"
        │
        ▼
FcmTokenValidityResponse { valid: boolean }   ← 소유자(memberId)는 노출하지 않음
```

| 결정 | 내용 |
|---|---|
| 비로그인 호출 허용 | 특정 회원과 무관한 조회라 `JwtAuthPathPolicy.FREE_PASS_PATH`와 `SecurityConfig.freePath` 양쪽에 `/api/v1/fcm/token/valid` 등록(한쪽만 열면 다른 쪽에서 막힘) |

**관련 컴포넌트**
- `FcmController.checkTokenValidity` — `@Operation(security = {})`는 Swagger 표기일 뿐 실제 인증 여부와 무관
- `RedisUserInfoService.isFcmTokenValid` — 역인덱스 `EXISTS` 조회

## 4. 발송 실패 시 무효 토큰 정리

발송 자체(`FcmNotificationSender.sendAlarm`)는 `ALARM_HISTORY_FLOW_DEV.md` §3 참고. 이 문서가 다루는 건
무효/미등록 토큰을 세션에서 떼어내는 부분뿐이다.

```
FcmNotificationSender.sendAll
  firebaseMessaging.sendEach 응답에서 UNREGISTERED/INVALID_ARGUMENT
        │
        ▼
detachQuietly(fcmToken) → RedisUserInfoService.detachFcmToken(fcmToken)
        │
        ▼
┌─ RedisLuaScript.detachFcmToken (원자 실행) ─────────────┐
│ 1. ownerId = GET fcm-token-owner-{token}, 없으면 종료   │
│ 2. 그 세션 원소에서 fcmToken/platform을 null로 리셋     │
│ 3. DEL fcm-token-owner-{token}                         │
└────────────────────────────────────────────────────────┘
```

| 결정 | 내용 |
|---|---|
| DB 장부 행은 지우지 않음 | `fcm_token`은 과거 등록 이력 보존 목적이라 Redis 정리와 무관 |

**관련 컴포넌트**
- `FcmNotificationSender.detachQuietly` — 정리 실패해도 로그만 남기고 다음 발송 때 재정리
- `RedisLuaScript.detachFcmToken` — 조회·세션 정리·역인덱스 삭제를 원자 실행

## 데이터 모델 — `fcm_token`

| 컬럼 | 의미 |
|---|---|
| `token` (유니크) | FCM 토큰 값 자체 — 자연키 |
| `last_acquired_at` | 마지막 (재)등록 시각 — 소유자가 안 바뀐 재등록도 갱신 |
| `ownership_transferred_at` | 소유자가 실제로 바뀐 마지막 시각 |
| `create_date` | 이 토큰을 시스템이 처음 본 시각(참고용) |

`FcmRepositoryAdvance.recordAcquisition(token, ownershipTransferred)`가 유일한 쓰기 경로(upsert) —
DB는 어떤 조회 경로에서도 쓰이지 않는다. `member_id`/`platform`/`deleted`/`latest` 컬럼은
`058-fcm-token-become-ledger.sql`에서 제거됐다.

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `app/src/main/java/com/yeogong/demo/fcm/controller/FcmController.java` | `POST /fcm/token`, `GET /fcm/token/valid` |
| `domain/src/main/java/com/yeogong/demo/fcm/dto/FcmTokenSaveRequest.java`, `FcmTokenValidityResponse.java` | 요청/응답 DTO |
| `domain/src/main/java/com/yeogong/demo/fcm/service/FcmService.java` | 토큰 등록·유효성 확인 오케스트레이션 |
| `domain/src/main/java/com/yeogong/demo/fcm/port/FcmPort.java`, `fcm/adapter/FcmPersistenceAdapter.java` | out port·구현(`recordAcquisition`) |
| `domain/src/main/java/com/yeogong/demo/fcm/repository/FcmRepositoryAdvance.java`, `FcmRepository.java` | `fcm_token` upsert |
| `domain/src/main/java/com/yeogong/demo/fcm/FcmToken.java` | 순수 장부 엔티티 |
| `domain/src/main/java/com/yeogong/demo/fcm/FcmPlatform.java` | `DeviceType` → `FcmPlatform` 변환 |
| `infra/src/main/java/com/yeogong/demo/fcm/service/FcmNotificationSender.java` | 발송(§4 무효 토큰 정리만 이 문서 범위, 발송 자체는 `ALARM_HISTORY_FLOW_DEV.md`) |
| `infra/src/main/java/com/yeogong/demo/redis/service/RedisUserInfoService.java` | 세션·FCM 바인딩의 실질적 소유자(`attachFcmToken`/`detachFcmToken`/`logOutSession`/`logOutAllDevices`/`getFcmSendTargets`) |
| `infra/src/main/java/com/yeogong/demo/redis/RedisLuaScript.java` | `attachFcmToken`/`detachFcmToken`/`setLoginUserInfo`/`logOutAllDevices` 원자 스크립트 |
| `domain/src/main/java/com/yeogong/demo/redis/dto/SessionEntry.java`, `FcmAttachResult.java` | 세션 리스트 원소 / attach 결과 값 객체 |
| `domain/src/main/java/com/yeogong/demo/member/port/MemberAuthStore.java` | `MAX_LOGIN_SESSIONS` 등 세션 저장소 인터페이스 |
| `app/src/main/java/com/yeogong/demo/security/handler/CustomLogOutHandler.java` | 현재 기기 세션 종료(§2) |
| `domain/src/main/java/com/yeogong/demo/member/service/MemberService.java` | 비밀번호 변경/재설정 시 전체 기기 로그아웃(§2) |
| `domain/src/main/java/com/yeogong/demo/member/repository/MemberAdvanceRepository.java` | 계정 동결 시 전체 기기 로그아웃(§2) |
| `infra/src/main/java/com/yeogong/demo/config/mq/RabbitMqManager.java` | 회원 탈퇴(`MEMBER_DELETE`) 시 전체 기기 로그아웃(§2) |
| `app/src/main/java/com/yeogong/demo/security/filter/JwtAuthPathPolicy.java`, `app/src/main/java/com/yeogong/demo/config/web/SecurityConfig.java` | `/api/v1/fcm/token/valid` free path 등록(§3) |
| `domain/src/main/resources/db/changelog/changes/058-fcm-token-become-ledger.sql` | `fcm_token` 컬럼 정리 마이그레이션 |

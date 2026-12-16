# FCM 토큰 ↔ 로그인 세션 연동 (개발자용)

> 파일 위치: `docs/FCM_TOKEN_SESSION_DEV.md`
> 로그인/로그아웃/refresh 세션 자체의 흐름은 [`LOGIN_FLOW_DEV.md`](./LOGIN_FLOW_DEV.md) 참고 — 이
> 문서는 그 위에 얹힌 FCM 토큰 귀속·발송 설계만 다룬다. 설계 배경(왜 Lua 스크립트로 원자성을
> 확보했는지, 왜 DB가 순수 장부로 격하됐는지 등)은 문서가 아니라
> `RedisUserInfoService.attachFcmToken`/`detachFcmToken`/`getFcmSendTargets`,
> `FcmRepositoryAdvance.recordAcquisition`의 클래스·메서드 주석 참고.

## 0. 핵심 원칙

**"지금 이 FCM 토큰이 누구 것인가"라는 질문의 정답은 전부 Redis에 있다.** DB(`fcm_token` 테이블)는
그 결정에 전혀 관여하지 않고, 언제 등록/소유자 변경이 있었는지만 기록하는 순수 장부다.

---

## 1. Redis 세션 리스트 — `member-refresh-sessions-{memberId}`

`LOGIN_FLOW_DEV.md` §11의 FIFO 리스트(최대 `RedisUserInfoService.MAX_LOGIN_SESSIONS`(3)개)는
그대로다. 원소가 refresh JWT 문자열이 아니라 `SessionEntry`를 JSON 직렬화한 값으로 바뀌었다:

```json
{"refreshToken": "<jwt>", "fcmToken": "<token 또는 null>", "platform": "ANDROID|IOS|WEB|null"}
```

`fcmToken`/`platform`은 로그인 직후엔 `null`이고 `POST /api/v1/fcm/token` 등록 시점에만 채워진다.
`RedisUserInfoService.setLoginUserInfo(id, member, refreshToken)` 시그니처는 그대로라, 로그인
흐름(`LoginFilter`/`CustomOAuth2LoginSuccessHandler`/`SocialAuthService`) 자체는 이 변경으로
건드리지 않았다.

## 2. 소유권 역인덱스 — `fcm-token-owner-{token}`

| 키 | 값 | TTL |
|---|---|---|
| `fcm-token-owner-{token}` | 현재 소유 memberId | 30일(등록/이전 시마다 갱신) |

---

## 3. FCM 토큰 등록 — 소유권 이전 흐름

```
POST /api/v1/fcm/token
  웹: refresh_token 쿠키에서 읽음 / 앱: body { token, refreshToken }
        │
        ▼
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
RedisLuaScript.attachFcmToken 스크립트 하나로 원자 실행:
  1. previousOwnerId = GET fcm-token-owner-{token}
  2. previousOwnerId 있으면 → 그 세션에서 fcmToken/platform을 null로 리셋(로그인 상태는 유지)
  3. memberId의 세션 리스트에서 refreshToken 일치 원소에 fcmToken/platform 채움
     └─ 못 찾으면(sessionFound=false) → 아무 것도 갱신하지 않고 종료
  4. sessionFound == true일 때만 SET fcm-token-owner-{token} = memberId (EX 30일)
        │
        ▼
sessionFound == false → log.warn만 남기고 종료(200)
sessionFound == true  → fcmRepositoryAdvance.recordAcquisition(token, ownershipTransferred)
```

**관련 컴포넌트**
- `RedisUserInfoService.attachFcmToken` — FCM 토큰을 현재 세션에 귀속시키고 필요시 이전 소유자에게서 떼어내는 진입점
- `RedisLuaScript.attachFcmToken` — 역인덱스 조회·이전 세션 정리·현재 세션 갱신·역인덱스 갱신을 원자 실행하는 Lua 스크립트
- `FcmRepositoryAdvance.recordAcquisition` — `fcm_token` 테이블(순수 장부, §5)에 등록/소유권 이전 이력 upsert

---

## 4. 로그아웃/만료 정리와의 상호작용

- **로그아웃**(`logOutSession`) — 세션 원소를 `LREM`으로 지우며, 그 역인덱스가 **여전히 이 회원을
  가리킬 때만** 함께 정리한다. `CustomLogOutHandler`는 `FcmService`를 더 이상 호출하지 않는다.
- **만료 세션 정리**(`purgeExpiredSessions`) — JSON을 파싱해 `refreshToken` JWT 만료 여부로 판단,
  파싱 실패 원소는 죽은 세션으로 간주해 정리. 지운 세션에 `fcmToken`이 있었다면 역인덱스도 그
  회원 소유일 때만 함께 지운다(`clearOwnerIndexIfOwnedBy`).
- **세션 밀림**(로그인 4번째 이상, `RedisLuaScript.setLoginUserInfo`) — `LTRIM`으로 밀려나는 원소에
  `fcmToken`이 있으면 같은 Lua 스크립트 안에서 역인덱스를 그 회원 소유일 때만 지운다.
- **회원 탈퇴**(`logOutAllDevices`, `RedisLuaScript.logOutAllDevices`) — 세션 리스트·회원 캐시 키를
  지우기 전에 세션에 붙은 fcm 토큰의 역인덱스를, 그 회원 소유일 때만 함께 지운다.

## 5. DB — `fcm_token`은 순수 장부

`FcmToken` 엔티티에서 `member`/`platform`/`deleted`/`latest` 필드를 전부 제거했다. 남은 필드:

| 컬럼 | 의미 |
|---|---|
| `token` (유니크) | FCM 토큰 값 자체 — 자연키 |
| `last_acquired_at` | 마지막 (재)등록 시각 |
| `ownership_transferred_at` | 소유자가 실제로 바뀐 마지막 시각 |
| `create_date` | 이 토큰을 시스템이 처음 본 시각(참고용) |

`FcmRepositoryAdvance.recordAcquisition(token, ownershipTransferred)`가 유일한 쓰기 경로(upsert) —
**DB는 어떤 조회 경로에서도 쓰이지 않는다.** 마이그레이션: `058-fcm-token-become-ledger.sql`.

## 6. 메시징(발송) — Redis에서 읽기

```
FcmNotificationSender.sendTicketNotificationsFromMq(events)
        │
        ▼
RedisUserInfoService.getFcmSendTargets(notifiableMemberIds)
  ← StringRedisTemplate.executePipelined로 전체 회원 세션 리스트를 1회 라운드트립 LRANGE
  ← 회원별 purgeExpiredSessions 후 fcmToken != null인 것만 Map에 담음
        │
        ▼
buildTicketMessage(SessionEntry, event)로 FCM Message 구성 후 발송
        │
        ▼ (실패 시 — 무효/미등록 토큰)
redisUserInfoService.detachFcmToken(token)   ← DB 장부 행은 지우지 않음(과거 등록 이력 보존)
```

**관련 컴포넌트**
- `RedisUserInfoService.getFcmSendTargets` — 파이프라인으로 전 회원 세션을 1회 조회해 발송 대상만 추림
- `RedisLuaScript.detachFcmToken` — 무효 토큰을 현재 세션에서 원자적으로 떼어내는 스크립트

---

## 7. 알려진 한계

- `logOutSession`은 애플리케이션 레벨 read-then-write(`LRANGE` 후 값 기준 `LREM`)다 — 인덱스 기준이
  아니라 값 기준이라 다른 요청이 먼저 바꿨다면 조용히 0건 삭제로 끝난다(다음 정리 시점에 처리됨).
- `saveFcmToken`에서 `sessionFound=false`(access는 살아있는데 refresh 세션이 이미 없어진 경우)를
  조용히 무시한다 — 클라이언트에 에러를 보여주지 않는 쪽을 택했다. 재검토 여지가 있다.
- FCM 등록 API가 refresh 토큰을 요구한다(웹: 쿠키, 앱: body) — 클라이언트가 로그인 상태가 아니면
  이 API를 호출하지 않는다는 전제.

## 8. FCM 토큰 유효성 확인 — `GET /api/v1/fcm/token/valid`

```
GET /api/v1/fcm/token/valid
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

**로그인 여부와 무관하게 호출 가능한 free path** — JWT 검증 레이어(`JwtAuthPathPolicy.FREE_PASS_PATH`)와
인가 레이어(`SecurityConfig.freePath`) 양쪽에 이 경로가 등록돼 있어야 한다(한쪽만 열면 다른 쪽에서
막힘). 두 레이어가 왜 독립적으로 막을 수 있는지는 `JwtAuthPathPolicy` 클래스 주석 참고.

`@Operation(security = {})`는 이 실행 흐름과 무관한 순수 Swagger 표기다 — 빼먹어도 실제 인증 여부는
바뀌지 않고, 문서상 "로그인 필요"처럼 잘못 보일 뿐이다.

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `fcm/FcmController.java` | `/api/v1/fcm/token`(POST), `/api/v1/fcm/token/valid`(GET) |
| `fcm/service/FcmService.java` (domain) | 토큰 등록·유효성 확인 오케스트레이션 |
| `fcm/service/FcmNotificationSender.java` (infra) | 티켓 알림 FCM 발송(`sendTicketNotificationsFromMq`) |
| `redis/RedisUserInfoService.java` | 세션·FCM 바인딩의 실질적 소유자(attach/detach/getFcmSendTargets 등) |
| `redis/RedisLuaScript.java` | attachFcmToken/detachFcmToken 원자 스크립트 |
| `redis/SessionEntry.java`, `FcmAttachResult.java` | 세션 리스트 원소 / attach 결과 값 객체 |
| `fcm/FcmToken.java`, `FcmRepositoryAdvance.java` | 순수 장부 엔티티/upsert 저장소 |
| `security/filter/JwtAuthPathPolicy.java`, `config/SecurityConfig.java` | `/api/v1/fcm/token/valid` free path 등록 |
| `db/changelog/changes/058-fcm-token-become-ledger.sql` | `fcm_token` 컬럼 정리 마이그레이션 |

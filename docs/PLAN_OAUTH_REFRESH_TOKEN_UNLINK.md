# OAuth 연동 refresh_token 저장 · 탈퇴 시 unlink

> 파일 위치: `docs/PLAN_OAUTH_REFRESH_TOKEN_UNLINK.md`
> 관련 코드: `com.yeogong.demo.member.*`, `com.yeogong.demo.security.service.*`
> 로그인 흐름 전체는 `docs/LOGIN_FLOW_DEV.md`(access/refresh TTL §개요, 조용한 재발급 §5), 탈퇴 cascade 표는 `docs/ENTITY_DELETE_CASCADE.md` §1 참고 — 이 문서는 겹치지 않는 provider refresh_token 캡처·unlink 설계만 다룬다.

## 개요

| 항목 | 값 |
|---|---|
| 구현 상태 | 완료(코드 재검증 완료). 남은 건 §4 검증 체크리스트뿐 |
| 저장 컬럼 | `member.provider_refresh_token`(TEXT, `OAuthRefreshTokenConverter`로 암호화) |
| LOCAL 회원 | 항상 `null`, 캡처·unlink 대상 아님 |
| 갱신 통로 | `Member.updateProviderRefreshToken(String)` 하나뿐 — null/blank는 기존 값 유지(필드 직접 대입 금지) |
| 구글 파라미터 | `access_type=offline`만 추가, `prompt=consent`는 쓰지 않음(재동의 없는 재로그인 시 refresh_token 미포함을 정상 시나리오로 전제) |
| 재시도 인프라 | 새 큐 없음 — `OAuthUnlinkRetryableException`만 던져 기존 outbox/inbox 재시도(`inbox_event` FAILED → 관리자 `InboxEventService` 재실행)에 편입 |

## 1. provider refresh_token 캡처 — 두 진입점

```
[A] 브라우저 리다이렉트 로그인
CustomOAuth2LoginSuccessHandler.onAuthenticationSuccess(authentication)
        │
        ▼
captureProviderRefreshToken(authentication, memberId)
  ├─ OAuth2AuthorizedClientService.loadAuthorizedClient(registrationId, principalName)
  │    (Spring Boot 기본값 — principal name 기준 in-memory. STATELESS 세션 정책과 무관한 별도 저장소)
  │    principalName = CustomOAuth2User.getName() = 회원 id(회원마다 분리된 키)
  ├─ authorizedClient == null 이거나 refreshToken 없음(재동의 없는 재로그인 등) → 아무 것도 안 함
  └─ refreshToken 있음 → MemberAdvanceRepository.updateProviderRefreshToken(memberId, value)

[B] 앱 SDK 로그인
SocialAuthService.login(request)
        │
        ▼
resolveProviderTokens(provider, providerToken, clientRefreshToken)
  ├─ KAKAO → KakaoAppTokenVerifier.verify(providerToken) 통과 후 clientRefreshToken 그대로 통과
  ├─ NAVER → NaverTokenRefreshClient.refresh(clientRefreshToken)(필수) → 갱신 응답의 refresh_token으로 교체
  ├─ GOOGLE → GoogleTokenExchangeClient.exchange(serverAuthCode) → exchanged.refreshToken()
  └─ APPLE  → AppleTokenExchangeClient.exchange(authorizationCode) → exchanged.refreshToken()
        │
        ▼
SocialLoginMemberService.resolveAndRecordLogin(profile, refreshTokenToStore)   [@Transactional]
        │
        ▼
Member.updateProviderRefreshToken(refreshTokenToStore)   ← null/blank면 무시(기존 값 유지)
```

| 결정 | 내용 |
|---|---|
| 캡처 지점을 하나로 묶음 | 저장 분기를 호출부마다 따로 두지 않고 `Member.updateProviderRefreshToken` 한 곳에 null/blank 가드를 둬서, 호출부가 늘어나도 방어 로직이 새지 않게 함 |
| 구글 serverAuthCode 교환 client | 별도 `GOOGLE_SERVER_CLIENT_ID/SECRET`를 만들지 않고 브라우저 리다이렉트와 동일한 `GOOGLE_CLIENT_ID/SECRET` 재사용(이미 client-secret을 쓰는 것 자체가 Web application 타입이라는 증거) |
| 애플 client_secret 이원화 | 브라우저(Services ID, `appleClientSecretGenerator`) vs 앱 SDK(Bundle ID, `appleAppClientSecretGenerator`) — `AppleClientSecretGenerator`에 sub만 다르게 준 두 `@Bean` |

**관련 컴포넌트**
- `CustomOAuth2LoginSuccessHandler.captureProviderRefreshToken` — 브라우저 리다이렉트 캡처
- `SocialAuthService.resolveProviderTokens` — 앱 SDK 교환/통과 분기, `GoogleTokenExchangeClient`/`AppleTokenExchangeClient`/`KakaoAppTokenVerifier`/`NaverTokenRefreshClient` 위임
- `SecurityConfig.providerAwareAuthorizationRequestResolver` — google에만 `access_type=offline` 주입

## 2. 탈퇴 시 unlink

진입점: `RabbitMqManager.processMemberEvent`(`MEMBER_DELETE`, outbox 소비). 재시도도 같은 메서드로 재진입(`OUTBOX_CDC_FLOW_DEV.md` 참고) — 탈퇴 전용 별도 재시도 경로 없음.

```
RabbitMqManager.processMemberEvent(DELETE)
        ├─▶ PerformanceUpdateService.closePerformancesByMember
        ├─▶ RedisUserInfoService.logOutAllDevices
        ▼
MemberOAuthUnlinkService.unlink(memberId)
        │
        ▼  member.getLoginType() 분기
  ├─ LOCAL  → SKIPPED_LOCAL(unlink 대상 아님)
  ├─ KAKAO  → POST kapi.kakao.com/v1/user/unlink  (Authorization: KakaoAK {kakao.admin-key}, target_id=providerId)
  ├─ GOOGLE → POST oauth2.googleapis.com/revoke?token={providerRefreshToken}
  ├─ NAVER  → GET .../oauth2.0/token?grant_type=refresh_token (access_token 교환) → grant_type=delete
  └─ APPLE  → POST appleid.apple.com/auth/revoke, Services ID로 먼저 시도 → ALREADY_INVALID면 Bundle ID로 1회 재시도
        │
        ▼  공통 응답 분류 (classify)
  ├─ 4xx            → ALREADY_INVALID(이미 무효/이미 해제) — 로그만
  ├─ refresh_token 없음 → NO_TOKEN — 로그만
  └─ 5xx·네트워크 예외 → RETRYABLE_FAILURE → OAuthUnlinkRetryableException 던짐
        │
        ▼ (예외 전파 — 탈퇴 자체는 이미 커밋된 뒤라 막지 않음)
inbox_event FAILED → 관리자 InboxEventService 재실행 시 processMemberEvent 재진입
```

| provider | 필요 토큰 | 비고 |
|---|---|---|
| KAKAO | `providerId`(refresh_token 불필요) | Admin Key 미설정 시 즉시 `RETRYABLE_FAILURE` |
| GOOGLE | `providerRefreshToken` | 없으면 `NO_TOKEN` |
| NAVER | `providerRefreshToken` | access_token 교환 실패(토큰 자체 무효) → `ALREADY_INVALID` |
| APPLE | `providerRefreshToken` | 발급 출처(Services ID/Bundle ID)를 컬럼으로 구분하지 않아 2단계 시도 |

**관련 컴포넌트**
- `MemberOAuthUnlinkService.classify` — 4xx/5xx 공통 분류
- `MemberOAuthUnlinkService.unlinkApple` — 발급 출처 미구분에 따른 2단계 재시도(알려진 한계)
- `OAuthUnlinkRetryableException` — 이 예외만 outbox/inbox 재시도 경로를 탄다

## 3. 알려진 한계

| 항목 | 내용 |
|---|---|
| 애플 발급 출처 미구분 | refresh_token이 브라우저/앱 중 어디서 발급됐는지 별도 컬럼 없음 — Services ID 실패 시 Bundle ID로 추가 HTTP 호출 발생(설계로 수용) |
| 구글 revoke 성공 ≠ 실제 세션 무효화 보장 | `/revoke`는 provider 표준 응답(4xx/5xx)만으로 분류하며, 그 이상의 provider 측 동작은 검증 범위 밖 |

## 4. 검증 필요 사항 (미검증 — 결정된 설계가 아니라 배포 후 수동 확인 대상)

| 항목 | 상태 |
|---|---|
| 구글 브라우저 로그인 1회 → `member.provider_refresh_token` 채워지는지 | 미검증 |
| 구글 앱 SDK(`requestServerAuthCode`) → 서버 교환 성공 여부 | 미검증 |
| 애플 브라우저/앱 두 경로 각각 refresh_token 저장 확인 | 미검증 |
| 탈퇴 후 각 provider 콘솔에서 실제 연동 해제 확인 + DLQ 미적재 확인 | 미검증 |
| `./gradlew build`(QueryDSL 등 포함 전체 빌드) | 미실행 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `domain/.../member/domain/entity/Member.java` | `providerRefreshToken` 필드, `updateProviderRefreshToken`(§1) |
| `domain/.../util/crypto/OAuthRefreshTokenConverter.java` | 컬럼 암호화 컨버터 |
| `common/.../util/crypto/OAuthRefreshTokenEncryptor.java` | 암복호화 구현 |
| `domain/.../db/changelog/changes/045-add-provider-refresh-token-to-member.sql` | `provider_refresh_token` 컬럼 추가 |
| `domain/.../member/repository/MemberAdvanceRepository.java` | `updateProviderRefreshToken(id, value)` |
| `app/.../security/handler/CustomOAuth2LoginSuccessHandler.java` | 브라우저 리다이렉트 캡처(§1-A) |
| `app/.../config/web/SecurityConfig.java` | `providerAwareAuthorizationRequestResolver`, `appleClientSecretGenerator`/`appleAppClientSecretGenerator` 빈 |
| `domain/.../member/dto/SocialLoginRequest.java` | 앱 SDK 요청 DTO — `providerRefreshToken`, provider별 `providerToken` 의미 |
| `infra/.../security/service/GoogleTokenExchangeClient.java` | serverAuthCode → token 교환(§1-B) |
| `infra/.../security/service/AppleTokenExchangeClient.java` | authorizationCode → token 교환(§1-B) |
| `infra/.../security/service/AppleIdentityTokenVerifier.java` | id_token 검증(allowed-audiences) |
| `infra/.../security/service/AppleClientSecretGenerator.java` | Services ID/Bundle ID 공용 JWT 생성기 |
| `infra/.../security/service/KakaoAppTokenVerifier.java` | 카카오 access_token 발급 앱(`app_id`) 검증(§1-B) |
| `infra/.../security/service/NaverTokenRefreshClient.java` | 네이버 refresh_token 갱신으로 access_token 재확인(§1-B) |
| `infra/.../member/service/SocialAuthService.java` | 앱 SDK 로그인 진입점(§1-B) |
| `domain/.../member/service/SocialLoginMemberService.java` | 회원 식별/생성 + refresh_token 저장 트랜잭션 |
| `infra/.../member/service/MemberOAuthUnlinkService.java` | 탈퇴 시 provider별 unlink(§2) |
| `common/.../exception/OAuthUnlinkRetryableException.java` | 재시도 트리거 전용 예외 |
| `infra/.../config/mq/RabbitMqManager.java` | `processMemberEvent`(DELETE) — unlink 호출 지점(§2) |
| `app/src/test/java/.../member/domain/entity/MemberTest.java` | `updateProviderRefreshToken` null/blank/정상값 케이스 |
| `app/src/test/java/.../member/service/MemberOAuthUnlinkServiceTest.java` | `classify` 4xx/5xx/네트워크 예외 분류 검증 |
| `app/src/test/java/.../member/service/SocialLoginMemberServiceTest.java` | 앱 SDK 교환 분기(KAKAO 검증/NAVER 갱신) 검증 |
| `app/src/test/java/.../security/service/KakaoAppTokenVerifierTest.java` | `app_id` 일치/불일치/미설정 분기 검증 |
| `app/src/test/java/.../security/service/NaverTokenRefreshClientTest.java` | refresh 응답 해석(`access_token` 없음/`refresh_token` 갱신 없음) 검증 |

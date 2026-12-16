# OAuth provider refresh_token 저장 + 탈퇴 시 unlink (task.md 전체 구현) — 작업 계획

> 상태: **Phase 1~6 구현 완료**(컴파일/관련 단위테스트 통과). `task.md`(브랜치 `fix/deleteMember`) 기반.
> 남은 건 Phase 7의 "실제 provider 왕복 검증"뿐 — 시크릿이 발급되기 전까지는 로컬에서 확인 불가하니
> 아래 Phase 7 체크리스트를 배포 후 수행할 것. 커밋은 아직 하지 않았다.

## Context

`task.md`가 이번 브랜치(`fix/deleteMember`)의 작업 목록이다(CLAUDE.md 컨벤션). 현재 코드베이스에는
OAuth provider(구글/카카오/네이버/애플)의 refresh_token을 저장하는 곳이 전혀 없다 — `Member`
엔티티에는 `providerId`만 있고, Spring Security의 `OAuth2Client` 관련 커스텀 저장소도 없다
(`RedisUserInfoService`의 refresh_token은 우리 서비스 자체 JWT용이라 무관). 회원 탈퇴
(`MemberService.delete()`)에도 provider unlink 호출이 전혀 없다. task.md 7개 항목을 전부 구현하는
것으로 범위를 확정했다(사용자 확인 완료 — 앱 SDK 계약 변경 포함, 시크릿 일부 미발급 상태로 진행).

**5번 항목(조사 요청)에 대한 답**: `JwtAuthFilter`(§5, `docs/LOGIN_FLOW_DEV.md`)의 조용한 재발급은
`redisUserInfoService.existRefreshToken(memberId)`(우리 자체 JWT refresh, Redis 30일)만 확인하고
새 accessToken을 찍어낼 뿐, provider 재인증을 전혀 거치지 않는다. 즉 "재로그인 = provider
refresh_token도 자연히 갱신됨"은 **조용한 재발급 경로 자체로는 성립하지 않는다** — provider
refresh_token은 사용자가 실제로 브라우저 리다이렉트나 앱 SDK로 다시 로그인할 때만 갱신 기회가 생긴다.

조사 과정에서 관련 버그를 하나 더 찾아 함께 고쳤다: `JwtUtility`의 accessToken TTL이 **90일**,
refreshToken(Redis `member-refresh-key-{id}`) TTL이 **30일**로, accessToken이 더 길게 잡혀 있었다.
조용한 재발급 분기는 accessToken이 만료되는 시점에 refresh 플래그가 아직 살아 있어야 의미가 있는데,
accessToken이 만료되는 90일째에는 refresh 플래그가 이미 60일 전에 사라진 뒤라 `existRefreshToken`이
항상 `false`였다 — **모든 사용자가 예외 없이 강제 재로그인을 당하는 상태**였다는 뜻이다(다른 곳에서
refresh 플래그 TTL을 갱신하는 경로도 없음을 확인함).

→ `JwtUtility.genAccessToken`을 90일 → **1일**로 조정해 이 대소 관계(refresh 30일 ≥ access 1일)를
정상화했다(refreshToken은 원래도 "1달"이라는 의도와 일치해 그대로 30일 유지). 이 변경으로:
- 조용한 재발급 분기가 실제로 도달 가능해졌다 — 로그인 후 30일 이내라면 매일 accessToken만 조용히
  재발급되고 provider 쪽으로는 아무 일도 일어나지 않는다(여전히 provider 재인증을 거치지 않음).
- 30일 넘게 활동이 없어 refresh 플래그가 사라지면 강제 재로그인(브라우저 리다이렉트/앱 SDK)을 거치게
  되는데, 이 시점에는 Phase 2/3에서 구현하는 `providerRefreshToken` 캡처 로직이 다시 실행되므로
  provider refresh_token을 갱신할 **기회**가 생긴다. 다만 이건 provider마다 다르다 — 카카오/네이버/
  애플은 매 authorization_code 교환마다 보통 새 refresh_token을 다시 내려주지만, 구글은 이미 동의가
  살아있는 계정이면 재로그인해도 `access_type=offline`만으로는 refresh_token을 다시 안 주는 경우가
  흔하다(`prompt=consent`를 강제하지 않는 한). 즉 "강제 재로그인 = provider refresh_token 갱신 보장"은
  아니고 "갱신 기회가 주기적으로 생긴다" 정도로 이해해야 한다.

상세 설명은 `docs/LOGIN_FLOW_DEV.md` §5-2에 정리해 뒀다.

## 설계 결정 요약 (근거)

- **저장 위치**: `Member.providerRefreshToken` 컬럼 신설 + `AttributeConverter` 암호화(기존
  `PhoneNumberConverter`/`AccountNumberConverter` + `AbstractFieldEncryptor` 패턴 그대로 재사용,
  `docs`에 새 패턴 안내 불필요할 만큼 기존과 동일).
- **조건부 갱신(1번)**: 저장 지점을 여러 곳(브라우저 리다이렉트 성공 핸들러, 앱 SDK 로그인)에 흩어
  두는 대신, `Member.updateProviderRefreshToken(String)` 도메인 메서드 **한 곳**에 `null`/blank
  가드를 박아 넣는다 — 호출부가 몇 곳이든 방어 로직이 새는 경우가 없다.
- **구글 refresh_token 미발급 문제**: `access_type=offline`만 추가하고 `prompt=consent`는 추가하지
  않는다. task.md 1번이 이미 "재동의 없는 재로그인 시 refresh_token 없음"을 정상 시나리오로 전제하고
  있으므로(그래서 조건부 갱신이 필요하다고 서술함), `prompt=consent`로 매번 강제 재동의를 시키면 이
  전제 자체가 무의미해지고 UX만 나빠진다. `access_type=offline` 없이는 애초에 구글이 refresh_token을
  전혀 안 주므로 이건 필수.
- **브라우저 리다이렉트 흐름에서 refresh_token 획득**: Spring Security가 code→token 교환을
  내부적으로 수행하고 결과를 `OAuth2AuthorizedClient`에 담아 저장한다. `SecurityConfig`가
  `authorizedClientRepository(...)`를 커스터마이즈하지 않았으므로 Spring Boot 기본값
  (`AuthenticatedPrincipalOAuth2AuthorizedClientRepository` → `InMemoryOAuth2AuthorizedClientService`,
  세션이 아니라 principal name 기준 in-memory)이 적용된다 — `STATELESS` 세션 정책과 충돌하는
  `HttpSessionOAuth2AuthorizedClientRepository`가 아니다. 따라서 `CustomOAuth2LoginSuccessHandler`가
  같은 요청 안에서 `OAuth2AuthorizedClientService.loadAuthorizedClient(registrationId, principalName)`로
  방금 발급된 refresh_token을 읽어올 수 있다 — 이 부분은 실제 provider 왕복이 있어야 눈으로 확인
  가능하니, 배포 후 구글 브라우저 로그인 1회로 `member.provider_refresh_token` 채워지는지 수동 확인
  필요(Phase 7 검증 항목).
- **애플 client_secret 이원화**: Apple 토큰 교환의 `client_id`/`client_secret` sub는 code 발급
  출처에 따라 다르다 — 브라우저 리다이렉트(Services ID, 기존 `AppleClientSecretGenerator`
  그대로) vs 앱 SDK `authorizationCode`(Bundle ID). 기존 `AppleClientSecretGenerator`를 재사용하되
  `sub` 인자만 다르게 준 두 번째 인스턴스를 만든다.
- **재시도/DLQ(2번)**: 새 큐를 만들지 않는다. `FailedEventType.MEMBER_DELETE`와
  `RabbitMqManager`의 `MEMBER_EVENT_QUEUE` DLQ 인프라(이미 구현됨, 최근 커밋 033e967 참고)를 그대로
  탄다 — unlink가 `RETRYABLE_FAILURE`일 때만 예외를 던져 기존 `batchRetryOperationsInterceptor` →
  DLQ → admin 재실행 경로에 자연스럽게 편입시킨다. `ALREADY_INVALID`는 재시도 무의미하므로 삼키고
  로그만 남긴다.

## Phase 1 — 저장 인프라(암호화 컬럼)

- `src/main/java/com/yeogong/demo/util/crypto/OAuthRefreshTokenEncryptor.java`,
  `OAuthRefreshTokenConverter.java`: `PhoneEncryptor`/`PhoneNumberConverter`를 그대로 본떠 작성.
  키 프로퍼티 `oauth.refresh-token.encryption.key` ← `${OAUTH_REFRESH_TOKEN_ENCRYPTION_KEY}`.
- `db/changelog/changes/045-add-provider-refresh-token-to-member.sql`: `member` 테이블에
  `provider_refresh_token TEXT` 컬럼 추가(암호문 길이가 가변적이라 VARCHAR 확장 마이그레이션을
  또 만들 필요 없게 TEXT로 잡는다).
- `Member.java`: `@Convert(converter = OAuthRefreshTokenConverter.class) private String
  providerRefreshToken;` 필드 + `public void updateProviderRefreshToken(String refreshToken) { if
  (refreshToken != null && !refreshToken.isBlank()) this.providerRefreshToken = refreshToken; }`.
- `MemberAdvanceRepository.java`: `updateLastLoginAt`과 동일한 형태로
  `@Transactional public void updateProviderRefreshToken(Long id, String refreshToken) {
  memberRepository.findById(id).ifPresent(m -> m.updateProviderRefreshToken(refreshToken)); }`.
- `application-dev.yaml`에 `oauth.refresh-token.encryption.key` 추가(phone/account 옆).

## Phase 2 — 브라우저 리다이렉트 로그인에서 캡처

- `SecurityConfig.java`:
  - `appleFormPostAuthorizationRequestResolver()`를 `providerAwareAuthorizationRequestResolver()`로
    일반화 — apple은 기존 그대로 `response_mode=form_post`, google은 `access_type=offline` 주입,
    나머지는 그대로 통과.
  - `AppleClientSecretGenerator`를 지역 변수 대신 `@Bean`으로 노출(기존 Services ID 버전, 이름
    `appleClientSecretGenerator`) — 토큰 교환 오버라이드 로직은 그대로 이 빈을 사용.
  - `apple.allowed-audiences`(`APPLE_ALLOWED_AUDIENCES`, 콤마 목록) 프로퍼티 추가.
  - 새 필드 `OAuth2AuthorizedClientService oAuth2AuthorizedClientService`를 생성자 주입으로 추가하고
    `CustomOAuth2LoginSuccessHandler` 생성 시 전달.
- `CustomOAuth2LoginSuccessHandler.java`: `OAuth2AuthorizedClientService` 의존성 추가.
  `onAuthenticationSuccess`에서 `authentication`을 `OAuth2AuthenticationToken`으로 캐스팅해
  `getAuthorizedClientRegistrationId()` + `getName()`으로 `OAuth2AuthorizedClient` 조회 →
  `getRefreshToken()`이 있으면 그 값으로 `memberAdvanceRepository.updateProviderRefreshToken(id,
  value)` 호출(null/blank는 엔티티 메서드가 알아서 무시). google/kakao/naver/apple(OIDC 포함) 전부
  이 한 곳을 공유하므로 4개 provider가 자동으로 커버됨(§3 다이어그램과 동일 구조).
- `AppleIdentityTokenVerifier.java`: 단일 `apple.bundle-id` 검사를 `apple.allowed-audiences`
  콤마 목록 기반 `Set<String>` 포함 여부 검사로 일반화(기존 `apple.bundle-id` 프로퍼티는 유지하되
  allowed-audiences 목록에 service-id/bundle-id를 함께 넣도록 문서화).

## Phase 3 — 앱 SDK 로그인 프로토콜 확장 (task.md 4번)

- `SocialLoginRequest.java`: `providerRefreshToken`(nullable) 필드 추가. `providerToken`의 의미를
  provider별로 문서화(GOOGLE: serverAuthCode / APPLE: authorizationCode(1회용) / KAKAO·NAVER:
  기존과 동일 access_token).
- 신규 `security/service/GoogleTokenExchangeClient.java`: `POST
  https://oauth2.googleapis.com/token`(`grant_type=authorization_code`, `code`, `client_id`/
  `client_secret`, `redirect_uri=""`) → `record GoogleTokenResponse(String accessToken, String
  refreshToken, String idToken)`. **별도 `GOOGLE_SERVER_CLIENT_ID/SECRET`를 새로 만들지 않고**
  브라우저 리다이렉트 로그인과 동일한 `spring.security.oauth2.client.registration.google.client-id/
  secret`(`GOOGLE_CLIENT_ID/SECRET`)을 재사용하기로 결정(사용자 확인) — 구글이 serverAuthCode 교환에
  요구하는 건 "Web application 타입 client"라는 조건뿐이고, 이 registration이 이미 client-secret을
  쓰고 있다는 것 자체가 그 조건을 만족한다는 증거라 분리할 이유가 없음. 관리할 시크릿을 하나 줄인다.
- 신규 `security/service/AppleTokenExchangeClient.java`: `POST
  https://appleid.apple.com/auth/token`(`grant_type=authorization_code`, `code`, `client_id=
  apple.bundle-id`, `client_secret=` 두 번째 `AppleClientSecretGenerator`(bundle-id를 sub로 서명,
  `@Bean(name="appleAppClientSecretGenerator")`로 `SecurityConfig`에 추가) 결과)
  → `record AppleTokenResponse(String accessToken, String refreshToken, String idToken)`.
- `SocialAuthService.java` 리팩터링:
  - `fetchProviderUserInfo`/`fetchProviderAttributes`를 대체할
    `ResolvedProviderTokens resolveProviderTokens(LoginType, String providerToken, String
    clientRefreshToken)` 추가 — `record ResolvedProviderTokens(Map<String,Object> attributes,
    String refreshTokenToStore)`:
    - KAKAO/NAVER: 기존 `fetchKakaoAttributes`/`fetchNaverAttributes` 그대로, `refreshTokenToStore
      = clientRefreshToken`(그대로 통과, 교환 없음).
    - GOOGLE: `googleTokenExchangeClient.exchange(providerToken)` → `fetchGoogleAttributes
      (exchange.accessToken())`(기존 메서드 재사용), `refreshTokenToStore = exchange.refreshToken()`.
    - APPLE: `appleTokenExchangeClient.exchange(providerToken)` →
      `appleIdentityTokenVerifier.verify(exchange.idToken())`(기존 검증기 재사용, identityToken
      직접 검증 경로는 폐기), `refreshTokenToStore = exchange.refreshToken()`.
  - `login()`에서 `resolveMember` 이후 `memberAdvanceRepository.updateProviderRefreshToken(member
    .getId(), tokens.refreshTokenToStore())` 호출.
  - `AppleResponse`/`GoogleResponse`/`KakaoResponse`/`NaverResponse` DTO는 변경 없음(속성 맵 형태가
    기존과 동일).

## Phase 4 — 탈퇴 시 unlink (task.md 2·3번)

- 신규 `member/service/MemberOAuthUnlinkService.java`:
  - `public void unlink(Long memberId)` — `memberRepository.findById(memberId)`로 (이미 상태만
    DELETED인) 회원 원본 조회 → `loginType`이 `LOCAL`이면 즉시 반환.
  - provider별 분기, 각각 `UnlinkOutcome { SUCCESS, ALREADY_INVALID, NO_TOKEN, RETRYABLE_FAILURE }`
    반환:
    - KAKAO: `POST https://kapi.kakao.com/v1/user/unlink`, `Authorization: KakaoAK
      {kakao.admin-key}`, `target_id_type=user_id&target_id={providerId}`. refresh_token 불필요
      (task.md 3번).
    - GOOGLE: `POST https://oauth2.googleapis.com/revoke?token={providerRefreshToken}`.
      `providerRefreshToken` 없으면 `NO_TOKEN`.
    - NAVER: refresh_token → access_token 교환(`grant_type=refresh_token`, 기존 naver
      registration의 client-id/secret 재사용) 후 `grant_type=delete`로 연동 해제. 교환용 새 클래스
      불필요, `MemberOAuthUnlinkService` 내부 private 메서드로 RestClient 직접 호출(기존
      `SocialAuthService`의 fetch* 스타일과 통일).
    - APPLE: `POST https://appleid.apple.com/auth/revoke`(`token_type_hint=refresh_token`).
      client_id/secret은 Services ID(브라우저) 조합으로 먼저 시도, 401/`invalid_client`류 응답이면
      Bundle ID(앱) 조합으로 1회 재시도(어느 흐름에서 발급된 refresh_token인지 컬럼으로 구분하지
      않기 때문 — Design Decisions 참고, 알려진 한계로 문서화).
  - HTTP 응답 분류 공통 규칙: 4xx → `ALREADY_INVALID`(이미 무효/이미 해제됨으로 간주, 로그만),
    5xx/타임아웃/`ResourceAccessException` → `RETRYABLE_FAILURE`. `RETRYABLE_FAILURE`만
    `OAuthUnlinkRetryableException`(신규, `RuntimeException` 서브클래스)을 던져 MQ 재시도를 유도.
- `RabbitMqManager.processMemberEvent`의 `DELETE` 분기에 `memberOAuthUnlinkService.unlink(event
  .memberId());`를 `redisUserInfoService.logOutUserInfo(...)` 다음, `archivePartner` 분기 이전에
  삽입 — "archivePartner는 맨 마지막"이라는 기존 주석·불변식은 그대로 유지, unlink 실패로 인한 전체
  이벤트 재시도 시에도 `deletePerformancesByMember`/`logOutUserInfo`는 멱등이라 안전(Explore 조사로
  확인됨). 메서드 상단 주석에 unlink 위치와 사유를 추가.
- **놓쳤다가 나중에 추가함**: `FailedEventService.retryMemberDelete()`(관리자 DLQ 수동 재실행,
  `deadletter/FailedEventService.java`)가 `processMemberEvent`의 DELETE 분기 로직을 **별도로 복제**해
  갖고 있다는 걸 처음엔 놓쳐서, `RabbitMqManager`에만 unlink를 넣고 이쪽엔 빠뜨렸었다(사용자가 질문해서
  발견). `MemberOAuthUnlinkService` 의존성을 `FailedEventService`에 추가하고
  `retryMemberDelete()`에도 동일한 위치(로그아웃 다음, 파트너 아카이브 이전)에 `memberOAuthUnlinkService
  .unlink(event.memberId())`를 삽입 — 두 경로(MQ 컨슈머 / 관리자 수동 재실행)가 완전히 같은 순서로
  동작하도록 맞춤. `FailedEventServiceRetryTest`/`FailedEventServiceTest`도 새 생성자 인자에 맞춰
  수정하고, unlink 호출·순서·`OAuthUnlinkRetryableException` 전파 케이스를 테스트에 추가함(11/11 통과).
- `application-dev.yaml`: `kakao.admin-key`(`KAKAO_ADMIN_KEY`)만 추가. `google.server.client-id/secret`
  는 만들지 않음(위 Phase 3 참고 — 브라우저용 `GOOGLE_CLIENT_ID/SECRET` 재사용). `google.allowed-
  audiences`(`GOOGLE_ALLOWED_AUDIENCES`)도 **끝내 만들지 않기로 결정**(사용자 확인) — 소비하는 코드가
  없었고, 있어도 android/ios native client_id는 이 흐름의 aud로 등장하지 않아 무의미했음(구글은 서버가
  직접 code↔token 교환을 하므로 aud 재검증 없이도 남의 앱용 토큰이 섞일 수 없음). 애플은 반대로
  `apple.allowed-audiences`가 실제로 `AppleIdentityTokenVerifier`에서 소비되므로 그대로 유지.

## Phase 5 — 테스트

기존 컨벤션(Explore 조사 결과: `CustomOAuth2ServiceTest`/`SocialAuthServiceTest` 전부 순수 Mockito
목킹, 실제 provider HTTP 호출 메서드는 검증 대상에서 제외)을 그대로 따른다.
- `Member.updateProviderRefreshToken` 조건부 로직 단위 테스트(null/blank/정상값 3케이스).
- `MemberOAuthUnlinkService`의 HTTP 응답 분류 로직(4xx/5xx/네트워크 예외 → 각 `UnlinkOutcome`)을
  Mockito `RestClient` 목킹으로 검증 — 실제 provider 호출 부분(URL, 실제 성공 응답)은 시크릿이 없어
  검증 불가하므로 기존 관례대로 제외하고 주석으로 명시.
- `SocialAuthService.resolveProviderTokens` 중 KAKAO/NAVER 분기(교환 없이 그대로 통과)만 단위
  테스트, GOOGLE/APPLE 교환 분기는 실제 HTTP가 필요해 기존 관례상 제외.
- `test-writing` 스킬을 실행 시점에 다시 불러 이 판단(Mockito vs 실인프라)을 재확인한다.

## Phase 6 — 문서 동기화

- `docs/LOGIN_FLOW_DEV.md`: §3/§4에 refresh_token 캡처/조건부 갱신 설명 추가, §4 표를 task.md 4번
  표 기준으로 갱신, §5 답변(§5-2 새 절)으로 "조용한 재발급은 provider 재인증을 거치지 않는다" 명시.
- `docs/ENTITY_DELETE_CASCADE.md`: OAuth unlink를 탈퇴 cascade 표에 새 행으로 추가(현재 이 문서에
  전혀 언급 없음 — Explore 조사로 확인됨).
- `docs-writing` 스킬을 코드 변경 완료 후 실행해 두 문서와 실제 diff가 어긋나지 않는지 재확인.

## Phase 7 — 검증

- [x] `./gradlew compileJava` / `compileTestJava` — 통과.
- [x] `./gradlew test --tests MemberTest --tests MemberOAuthUnlinkServiceTest --tests
      SocialAuthServiceTest --tests CustomOAuth2ServiceTest`(Mockito 기반이라 인프라 불필요) — 17개
      전부 통과.
- [ ] `./gradlew build`(전체 빌드, QueryDSL 등 포함) — 아직 실행 안 함, 필요시 추가로 돌릴 것.
- **실제 provider 검증은 이번 세션에서 불가능**: `APPLE_TEAM_ID/KEY_ID/PRIVATE_KEY`,
  `KAKAO_ADMIN_KEY` 등 다수가 아직 미발급(task.md 6번, 기존
  `AppleClientSecretGenerator`의 TODO와 동일한 상황)이라 실제 로그인/교환/unlink 왕복은 로컬에서
  돌려볼 수 없다. 시크릿 발급 후 수동 확인이 필요한 항목을 PR 설명에 체크리스트로 남긴다:
  1. 구글 브라우저 로그인 1회 → `member.provider_refresh_token` 채워지는지
  2. 구글 앱 SDK(`requestServerAuthCode`) → 백엔드 교환 성공 여부
  3. 애플 브라우저/앱 두 경로 각각 refresh_token 저장 확인
  4. 탈퇴 후 각 provider 콘솔에서 실제 연동 해제 확인 + DLQ에 안 쌓이는지

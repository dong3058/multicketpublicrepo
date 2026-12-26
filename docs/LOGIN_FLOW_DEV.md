# 로그인 전체 흐름

> 파일 위치: `docs/LOGIN_FLOW_DEV.md`
> 회원 상태(PENDING/COMPLETE/FROZEN/BANNED/DELETED) 전이 규칙은 [`MEMBER_STATUS_FSM.md`](./MEMBER_STATUS_FSM.md) 참고.
> 모든 REST 컨트롤러 경로는 `ApiVersionPathConfig`가 일괄로 `/api/v1`을 붙인다(필터는 컨트롤러가 아니라 경로를 직접 등록하므로 이미 `/api/v1`을 포함).

## 0. 개요

| 항목 | 값 |
|---|---|
| 로컬 로그인 | `POST /api/v1/member/request/login` — `LoginFilter`가 컨트롤러 전에 가로챔 |
| OAuth2 브라우저 리다이렉트 | `GET /api/v1/oauth2/authorization/{google\|kakao\|naver\|apple}` — Spring Security `oauth2Login` |
| OAuth2 클라이언트 SDK 토큰 | `POST /api/v1/member/oauth2/login` — `SocialAuthController` |
| JWT 검증 | 모든 요청 — `JwtAuthFilter` |
| access 재발급 | `POST /api/v1/member/token/refresh` — `TokenController` |
| 로그아웃 | `POST /api/v1/member/logout` — `CustomLogOutHandler`(`LogoutSuccessHandler`) |
| access 수명 | 1일 (`JwtUtility.genAccessToken`) |
| refresh 수명 | 30일, 고정(회전 없음) |
| 회원당 최대 동시 세션 | `MemberAuthStore.MAX_LOGIN_SESSIONS` = 3 (FIFO, 초과 시 가장 오래된 세션 축출) |
| 로그인/비밀번호변경 실패 한도 | `MAX_LOGIN_FAIL_COUNT`/`MAX_PASSWORD_CHANGE_FAIL_COUNT` = 5, 1시간 창 |
| 인증코드 실패 한도 | `MAX_AUTH_CODE_FAIL_COUNT` = 5 (코드 폐기) / `MAX_PASSWORD_RESET_FAIL_COUNT` = 5 (계정 동결) |
| 동결 인증메일 발송 한도 | `MAX_FROZEN_AUTH_MAIL_PER_HOUR` = 5 |
| 기기 식별 | OS(`DeviceType`)가 아니라 refresh 토큰 원문 — `X-Device-Id`/`device_id` 방식 폐지됨 |
| 웹 토큰 전송 | access=`Authorization` 헤더, refresh=`refresh_token` httpOnly 쿠키(`RefreshCookieSupport`, `Secure`+`SameSite=None`, dev는 `cookie.secure=false`로 `Lax`) |
| 앱 토큰 전송 | access·refresh 모두 JSON body(`accessToken`/`refreshToken`) |
| 웹/앱 판별 | `DeviceTypeResolver` — User-Agent에 `ios`/`android` 포함 여부만 검사, 없으면 WEB |

## 1. 회원가입 — 로컬 계정(`POST /api/v1/member/request/signUp`)

`MemberCreateRequest.toEntity`가 `memberType`을 항상 `CREATOR`로 고정한다 — 로컬 이메일/비밀번호 가입은 창작자 전용 경로이고, 관객(AUDIENCE)은 전부 §3/§4의 소셜 로그인에서 자동 생성된다.

```
[1] POST /api/v1/mail/send    { email }              → 인증코드 생성, Redis 5분 TTL 저장 + 메일 발송
[2] POST /api/v1/mail/verify  { email, authCode }     → 코드 일치 시 Redis "이메일 인증 완료" 플래그 저장(10분 TTL)
[3] POST /api/v1/member/request/signUp  { email, nickName, password, consents? }
        │
        ▼
EmailVerifiedAop  (@EmailVerified(email="#request.email") — 트랜잭션 시작 전)
  redisUserInfoService.checkAndDeleteEmailVerified(email)   ← [2] 플래그 원자적 조회+삭제
  └─ false → RuntimeException("이메일 인증이 되지않았습니다")
        │
        ▼  ── MemberService.create @Transactional ──
memberPort.checkExist(email)                 ← 이미 가입된 이메일이면 예외
emailWhiteList = EmailWhiteList.checkExist(emailDomain)  ← 도메인 판정값만 계산해 저장(아래 참고)
memberPort.saveMember(toEntity(..., MemberStatus.COMPLETE, emailWhiteList))
memberConsentService.saveSignupConsents(saved, request.getConsents())
```

| 상태 | 내용 |
|---|---|
| 현재 동작 | 화이트리스트 도메인 여부와 무관하게 전부 `COMPLETE`로 즉시 가입 완료. `EmailWhiteList.checkExist` 결과는 회원 행에 그대로 저장되지만 가입 자체를 막지 않는다 |
| 코드상 휴면 경로 | `MemberService.create` 안에 비화이트리스트 도메인을 `PENDING`+`InquiryType.MEMBER_STATUS` 문의 생성으로 보내는 블록이 주석 처리되어 있음(복원 시 해당 주석만 해제) |
| 영향 | `MemberStateMachineConfig`의 `PENDING→COMPLETE(APPROVE)` 전이와 `InquiryService.handleReject`(PENDING 회원 하드 삭제)는 FSM/문의 처리 코드로는 살아있지만, 현재 운영 코드에는 `PENDING` 회원을 만드는 경로가 없어 호출되지 않음 |

**관련 컴포넌트**
- `EmailVerifiedAop` / `@EmailVerified` — 회원가입·이메일 변경·동결 해제·비밀번호 재설정 공용 이메일 인증 확인(트랜잭션 전)
- `EmailWhiteList` — 가입 이메일 도메인 판정값(현재는 상태 결정에 쓰이지 않음)
- `InquiryService.handleComplete`/`handleReject` — `MEMBER_STATUS` 문의 승인/반려(현재 생성 경로 없음)

## 2. 로컬 로그인 (`POST /api/v1/member/request/login`)

`LoginFilter`(`UsernamePasswordAuthenticationFilter` 서브클래스, `SecurityConfig`가 그 앞에 등록) — 컨트롤러에 도달하지 않는다(`AuthDocController.login()`은 Swagger 문서화 전용).

```
POST /api/v1/member/request/login   { mail, password }
        │
        ▼
LoginFilter.attemptAuthentication — { mail, password } 파싱 → request 속성 loginEmail 저장
        │
        ▼
authenticationManager.authenticate(UsernamePasswordAuthenticationToken(mail, password))
        │
        ▼
DaoAuthenticationProvider → CustomUserDetailService.loadUserByUsername(mail)
  ┌────────────────────────────────────────────────────────────────────────┐
  │ memberPort.findByEmail(mail) 없음 / loginType != LOCAL                  │
  │   → NonMemberException(MEMBER_NOT_FOUND)                                │
  │ isDeleted() → NonMemberException(MEMBER_NOT_FOUND)                     │
  │ PENDING  → NonMemberException(MEMBER_PENDING)                          │
  │ FROZEN   → mailService.sendFrozenAuthCode(email) → MailAuthError(MEMBER_FROZEN) │
  │ BANNED   → NonMemberException(MEMBER_BANNED)                           │
  │ (그 외 상태) && !redis.checkAndDeleteEmailVerified(email)               │
  │   → mailService.sendAuthCode(email, AUTH) → MailAuthError(EMAIL_NOT_VERIFIED) │
  │ 통과 → CustomUserDetail(member)                                         │
  └────────────────────────────────────────────────────────────────────────┘
        │
        ▼  (BCrypt 대조는 DaoAuthenticationProvider)
        ├─ [성공] LoginFilter.successfulAuthentication
        │     deviceType = deviceTypeResolver.resolve(request)
        │     redisUserInfoService.resetLoginFailCount(email)
        │     accessToken/refreshToken 발급 → redisUserInfoService.setLoginUserInfo(id, Member원본JSON, refreshToken)
        │     memberRepository.updateLastLoginAt(id)
        │     웹 → 200, 헤더 Authorization + Set-Cookie refresh_token (바디 없음)
        │     앱 → 200, 바디 { accessToken, refreshToken }
        │
        └─ [실패] LoginFilter.unsuccessfulAuthentication
              BadCredentialsException(비밀번호 불일치)
                redisUserInfoService.incrementLoginFailCount(email)  ← Lua, 최초 실패 TTL 1시간
                ├─ 0 반환(5회 도달) → freezeMemberByEmail(LOGIN_FAILURE) → 423 LOCKED, data{remainingAttempts:0}
                └─ 1~4 → 400, data{remainingAttempts}
              그 외 AuthenticationException → §2-1
```

### 2-1. 실패 코드 매핑 (`LoginFilter.resolveLoginFailureCode`)

| 예외 | code(data) | HTTP |
|---|---|---|
| `NonMemberException(MEMBER_NOT_FOUND\|MEMBER_PENDING\|MEMBER_BANNED)` | 해당 코드명 | BANNED만 403, 나머지 401 |
| `MailAuthError(MEMBER_FROZEN\|EMAIL_NOT_VERIFIED)` | 해당 코드명 | 401 |
| code가 null인 인스턴스(§3·`SocialAuthService` 공유 예외) | null | 401 |

응답은 `ApiResponseUtil`(`msg`/`data`) envelope으로 통일 — 423/400 분기(`remainingAttempts`) 포함 전부 `sendErrorResponse` 한 경로.

> `NonMemberException`/`MailAuthError`는 반드시 `AuthenticationException`을 상속해야 `unsuccessfulAuthentication`/`CustomOAuth2LoginFailer`가 가로챌 수 있다 — 순수 `RuntimeException`이면 필터 체인 밖으로 새어나가 500이 된다.

**관련 컴포넌트**
- `LoginFilter` — 로컬 로그인 필터(성공/실패 응답, 세션 생성)
- `CustomUserDetailService.loadUserByUsername` — 상태별 인증 예외 분기
- `LoginFailureCode` — 401/423 응답 data 코드 enum
- `Member.recordFreeze(FreezeReason)` — 마지막 동결 사유·시각 기록

## 3. OAuth2 브라우저 리다이렉트 (`GET /api/v1/oauth2/authorization/{registrationId}`)

Spring Security 표준 Authorization Code 흐름. `registrationId` ∈ {google, kakao, naver, apple}. google/kakao/naver는 `CustomOAuth2Service`(`DefaultOAuth2UserService`), apple만 OIDC라 `CustomOidcOAuth2Service`(`OidcUserService`) — 차이는 §3-2.

```
GET /api/v1/oauth2/authorization/{registrationId}
        │  (OAuth2AuthorizationRequestRedirectFilter + providerAwareAuthorizationRequestResolver)
        ▼
브라우저 → provider 인증 화면 (apple은 response_mode=form_post, google은 access_type=offline 추가 — §3-2)
        │  (사용자 로그인/동의)
        ▼
GET/POST /login/oauth2/code/{registrationId}   ← provider 콜백 (OAuth2LoginAuthenticationFilter)
        │
        ▼
CustomOAuth2Service.loadUser(userRequest)
  super.loadUser() → provider userinfo 호출 → createOAuth2Response(registrationId, userData)
        │
        ▼
resolveMember(response)
  [1차] memberPort.findByLoginTypeAndProviderId(provider, providerId)
  [2차, 1차 미발견 시만] memberPort.findByEmail(email)
  ┌───────────────────────────────────────────────────────────────┐
  │ 존재 → member.assertSocialLoginAllowed(response.getProvider()) │
  │          LOCAL 계정 / 가입 당시와 다른 제공자 → NonMemberException │
  │          isDeleted() → NonMemberException                      │
  │        isFrozen() → sendFrozenAuthCode + MailAuthError(FROZEN) │
  │        그 외 → whenExistMember(member)                         │
  │ 미존재 → whenNotExistMember(response)                          │
  │   Member.builder()...memberType(AUDIENCE).emailWhiteList(NONE) │
  │     .memberStatus(COMPLETE).build() → memberPort.saveMember    │
  │   (year/month/day/gender는 비워둠 — PortOne 본인인증 전용 영역) │
  └───────────────────────────────────────────────────────────────┘
        │
        ▼
CustomOAuth2LoginSuccessHandler.onAuthenticationSuccess
  refreshToken 발급 → memberRepository.updateLastLoginAt
  redisUserInfoService.setLoginUserInfo(id, Member원본JSON, refreshToken)
  captureProviderRefreshToken(authentication, id)   ← §3-3
  refreshCookieSupport.attach(response, refreshToken)   ← 항상 웹 리다이렉트이므로 무조건 쿠키
  response.sendRedirect(oauth2.redirect-url)   ← access는 여기서 전달하지 않음(프론트가 /token/refresh로 받음)
        │
        ▼ [실패] CustomOAuth2LoginFailer.onAuthenticationFailure
  MailAuthError/NonMemberException → 400 상태만 세팅, 바디 없이 반환(TODO: 프론트 스킴 리다이렉트 미구현)
  그 외 → 400 + ApiResponseUtil.FailApiResponse(message)
```

> **BANNED 처리 공백**: `CustomUserDetailService`(§2)는 BANNED를 명시적으로 막지만, `assertSocialLoginAllowed(provider)`는 LOCAL/제공자 불일치/탈퇴만 검사하고 BANNED는 걸러내지 않는다 — BANNED 계정도 OAuth2 로그인·토큰 발급 자체는 성공하고, 이후 §5 `JwtAuthFilter`가 403으로 막는다(§9).

### 3-1. 회원 조회 우선순위

| 순서 | 기준 | 비고 |
|---|---|---|
| 1차 | `(loginType, providerId)` | `029-add-member-login-type-provider-id-index.sql` 복합 인덱스 사용 |
| 2차 | `email` | 1차 미발견 시만, LOCAL 계정과의 충돌 감지 등 안전망 |

### 3-2. 애플만 다른 점

| 구분 | google/kakao/naver | apple |
|---|---|---|
| userService 등록 | `userService(CustomOAuth2Service)` | `oidcUserService(CustomOidcOAuth2Service)` |
| 사용자 정보 획득 | REST userinfo 호출 | id_token 클레임 그대로(REST 호출 없음) |
| 인가 요청 추가 파라미터 | google만 `access_type=offline` | `response_mode=form_post`(없으면 `/auth/authorize`가 `invalid_request`) |
| 닉네임 | provider 제공 | 항상 랜덤 UUID(`AppleResponse.getNickName()`) — name은 최초 1회 form으로만 오고 id_token엔 없음 |
| 프로필 이미지 | 제공 | 없음(`null`) |

`SecurityConfig.providerAwareAuthorizationRequestResolver()`가 `DefaultOAuth2AuthorizationRequestResolver`(base `/api/v1/oauth2/authorization`)를 감싸 registrationId별 `additionalParameters`를 주입한다. 콜백 수신 필터(`OAuth2LoginAuthenticationFilter`)는 메서드 제한이 없고 `getParameter`가 GET/POST를 동일하게 읽어 추가 코드 변경이 필요 없다.

### 3-3. provider refresh_token 캡처

```
CustomOAuth2LoginSuccessHandler.captureProviderRefreshToken(authentication, memberId)
        │
        ▼
authentication → OAuth2AuthenticationToken 캐스팅
        │
        ▼
oAuth2AuthorizedClientService.loadAuthorizedClient(registrationId, principalName)
  ← Spring Boot 기본 in-memory 구현(principal name 기준), STATELESS 세션과 충돌 없음
  principalName = CustomOAuth2User.getName() = 회원 id(이전엔 고정 문자열이라 동시 로그인한 다른 회원의 토큰과 키가 겹쳤음)
        │
        ▼
authorizedClient.getRefreshToken() == null?
  ├─ true  → 아무 것도 하지 않음(재동의 없는 재로그인 등)
  └─ false → memberRepository.updateProviderRefreshToken(memberId, refreshToken)
               → Member.updateProviderRefreshToken()이 null/blank만 무시하는 조건부 갱신
```

google/kakao/naver/apple 4개 provider가 이 핸들러 하나를 공유한다. 저장값은 `OAuthRefreshTokenConverter`(AES-256-GCM)로 암호화(`045-add-provider-refresh-token-to-member.sql`). 탈퇴 시 provider unlink에 사용(`docs/ENTITY_DELETE_CASCADE.md`).

**관련 컴포넌트**
- `CustomOAuth2Service`/`CustomOidcOAuth2Service` — provider별 회원 조회/생성
- `CustomOAuth2LoginSuccessHandler` — JWT 발급·세션 저장·provider refresh_token 캡처·리다이렉트
- `GoogleResponse`/`KakaoResponse`/`NaverResponse`/`AppleResponse` — provider 응답 어댑터

## 4. OAuth2 클라이언트 SDK 토큰 로그인 (`POST /api/v1/member/oauth2/login`)

앱/프론트가 provider SDK로 직접 로그인해 이미 provider 토큰을 가진 경우의 REST API. §3과 별개 진입점, 필터가 아니라 컨트롤러가 처리.

| provider | 앱이 보내는 `providerToken` | `providerRefreshToken` | 서버 처리 |
|---|---|---|---|
| KAKAO | access_token | 선택 | `KakaoAppTokenVerifier.verify` — `/v1/user/access_token_info`의 `app_id`가 `kakao.app-id`(`KAKAO_APP_ID`)와 다르면 404, 그 외엔 그대로 사용(교환 없음) |
| NAVER | access_token(검증엔 쓰지 않음) | **필수**, 없으면 400 | `NaverTokenRefreshClient.refresh`로 재발급받은 access_token/refresh_token만 사용 — 네이버는 발급 앱 식별 API가 없어 refresh 성공 여부로만 우리 앱 토큰인지 확인(실패 시 404) |
| GOOGLE | `serverAuthCode`(1회용, `requestServerAuthCode` 별도 발급) | — | `GoogleTokenExchangeClient`가 `/token` 교환 → refresh_token 획득 |
| APPLE | `authorizationCode`(1회용, 5분 만료) | — | `AppleTokenExchangeClient`가 `/auth/token` 교환 → refresh_token 획득, 실패 시 재시도 없음(코드 1회성) |

> **호환성(breaking)**: NAVER는 `providerRefreshToken`이 선택값 → 필수값으로 바뀜 — 생략하면 400.

```
POST /api/v1/member/oauth2/login   { provider, providerToken, providerRefreshToken? }
  [FREE_PASS_PATH + freePath 둘 다 등록 — 로그인 전 호출]
        │
        ▼
SocialAuthController.login — deviceType = deviceTypeResolver.resolve(httpRequest)
        │
        ▼
SocialAuthService.login(request)   [트랜잭션 없음 — provider 네트워크 호출을 DB 커넥션 밖에서 처리]
        │
        ▼
resolveProviderTokens(provider, providerToken, providerRefreshToken)
  KAKAO  → kakaoAppTokenVerifier.verify(providerToken) 실패 시 404 → fetchKakaoAttributes(providerToken)
  NAVER  → providerRefreshToken 없으면 400 → naverTokenRefreshClient.refresh(providerRefreshToken) 실패 시 404
             → fetchNaverAttributes(갱신된 access_token), refreshTokenToStore = 갱신 응답의 refresh_token
  GOOGLE → googleTokenExchangeClient.exchange() → fetchGoogleAttributes(교환된 access_token)
  APPLE  → appleTokenExchangeClient.exchange() → appleIdentityTokenVerifier.verify(id_token)
  실패(구글/애플 교환) → SocialTokenExchangeException(§4-1)
        │
        ▼
profile = Google|Kakao|Naver|AppleResponse(attributes)
profile.getEmail() == null → NonMemberException
        │
        ▼
┌─ SocialLoginMemberService.resolveAndRecordLogin(profile, refreshTokenToStore)  [@Transactional] ──┐
│ resolveMember(profile) — §3-1과 동일한 1차/2차 조회                                                │
│   존재 → member.assertSocialLoginAllowed(provider) + isFrozen() 분기(§3과 동일)                    │
│   미존재 → createMember(profile) — memberType(AUDIENCE), memberStatus(COMPLETE)                    │
│ member.updateLastLoginAt()                                                                         │
│ member.updateProviderRefreshToken(refreshTokenToStore)  ← §3-3과 동일 조건부 갱신                   │
└──────────────────────────────────────────────────────────────────────────────────────────────────┘
        │  (커밋 후)
        ▼
accessToken/refreshToken 발급 → redisUserInfoService.setLoginUserInfo(id, Member원본JSON, refreshToken)
        │
        ▼  SocialAuthService는 항상 둘 다 채워 반환 — 웹/앱 분기는 컨트롤러가 담당
        ▼
deviceType != WEB → 200 { accessToken, refreshToken, member }
deviceType == WEB → 헤더 Authorization + Set-Cookie refresh_token, 200 { accessToken:null, refreshToken:null, member }
```

### 4-1. 구글/애플 코드 교환 실패 — `SocialTokenExchangeException`

| provider 응답 | 우리 응답 | 이유 |
|---|---|---|
| 4xx(`invalid_grant` 등) | 400 | 요청 자체 문제(코드 만료/재사용 등) |
| 5xx/응답 읽기 실패 | 502 | provider 쪽 문제 |

`GlobalExceptionHandler.handleSocialTokenExchangeException`이 provider 원본 `error` 필드를 `data`·로그에 그대로 싣는다(404 `NonMemberException`과 구분해 앱이 재로그인 유도 UX로 처리하도록).

**관련 컴포넌트**
- `SocialAuthService` — provider 토큰 검증·교환, JWT 발급·세션 캐싱(트랜잭션 없음)
- `SocialLoginMemberService` — 회원 식별/생성/복구 + 로그인 기록(트랜잭션)
- `GoogleTokenExchangeClient`/`AppleTokenExchangeClient` — 1회용 코드 → 토큰 교환
- `KakaoAppTokenVerifier` — 카카오 access_token의 발급 앱(`app_id`) 확인
- `NaverTokenRefreshClient` — 네이버 refresh_token 갱신으로 access_token이 우리 앱 발급인지 확인

## 5. 매 요청 JWT 인증 (`JwtAuthFilter`)

`UsernamePasswordAuthenticationFilter` 뒤, `RateLimitFilter` 앞. 경로 예외는 `JwtAuthPathPolicy` 한 곳에 모여 있고 `SwaggerConfig`도 동일 클래스를 참조한다.

| 목록 | 의미 |
|---|---|
| `FREE_PASS_PATH`(prefix 매칭) | `shouldNotFilter` — 필터 자체를 건너뜀. 회원가입·비밀번호재설정·로그아웃·소셜로그인·refresh재발급·공연 목록/상세·배너·축제·공지·약관·FCM 토큰 검증 등 로그인 불필요 공개 경로(`JwtAuthPathPolicy.java` 목록이 원본) |
| `OPTIONAL_AUTH_PATH`(정확 일치+정규식) | 토큰이 **없을 때만** 익명 통과(있으면 검증). `/api/v1/member/auth/request`·`/auth/check`(EMAIL_FIND), `/api/v1/performances`·`/recommend`·`/imminent`·`/{id}`(v1/v2), `/api/v1/overseas/performances` |
| `AUTH_CHECK_EXEMPT_PATH`(정확 일치) + `isOptionalAuthPath` 전체 | 본인인증(authCheck) 게이트만 면제, JWT 자체는 필요. `/api/v1/member/auth/request`·`/auth/check`·`/me`, `DELETE /api/v1/member` + `OPTIONAL_AUTH_PATH` 전부 |

> `SecurityConfig.freePath`(인가 레벨 permitAll)와 `JwtAuthPathPolicy`의 목록은 **서로 다른 목록**이라 새 공개 경로 추가 시 양쪽 다 갱신 필요 — 한쪽만 열면 다른 쪽에서 막힘. `SecurityConfigFreePathConsistencyTest`가 `FREE_PASS_PATH → freePath` 방향만 자동 검증.

```
모든 요청
        │
        ▼
token = jwtUtility.getTokenFromHeader(Authorization)
        │
        ▼
token == null && isOptionalAuthPath(uri) → 익명 통과
        │
        ▼
token == null || !validToken(token) → 400 "토큰이 없거나 유효하지 않는 토큰입니다"
        │
        ▼
!isCategory(token, ACCESS) → 400 "access 토큰이 아닙니다"   (access/refresh 클레임 구조가 같아 필요한 체크)
        │
        ▼
isExpire(token) → 401 "/api/v1/member/token/refresh로 재발급받거나 다시 로그인"
        │
        ▼  [유효]
claims → memberId
member = getMemberInfo(memberId)   ← Redis 캐시 우선, 미스 시 DB 조회 후 캐시 세팅(§5-1)
  없음 → 400 "없는 회원입니다"
        │
        ▼
memberStatus != COMPLETE → 403, MemberStatusMessages.resolve(status), data=status.name()
        │
        ▼
memberType != AUDIENCE && !authCheck && !isAuthCheckExempt(uri, method) → 428 "본인인증이 필요합니다"
  (관객은 이 게이트 대상 아님 — 본인인증 없이 PATCH /api/v1/member/me로 직접 입력 가능)
        │
        ▼
SecurityContextHolder에 CustomUserDetail 세팅 → filterChain 계속
```

**관련 컴포넌트**
- `JwtAuthFilter` — 토큰 유효성·회원 상태·본인인증 게이트 순서대로 확인
- `JwtAuthPathPolicy` — 예외 경로 단일 소스

### 5-1. `member-info-key-{세대}-{id}` 캐시

```
getMemberInfo(memberId)
        │
        ▼
redisUserInfoService.getUserInfo(memberId)   ← GET member-info-key-{현재세대}-{id}
  ├─ [미스] memberRepository.findById → 없음/isDeleted() → 빈 값
  │         있음 → Member 원본 JSON으로 캐시 세팅 후 반환
  └─ [히트] Member.class로 역직렬화 → 실패 시 catch에서 빈 값(DB 폴백 없음)
```

| 주의점 | 내용 |
|---|---|
| 캐싱 값 | 반드시 `Member` 엔티티 원본 — `MemberResponse`(id 없음, 계산 필드 포함) 등 다른 DTO를 넣으면 역직렬화 실패 → "없는 회원입니다" |
| 순환참조 | `GenreAssociation.member`/`.performance`에 `@JsonIgnore` — 없으면 관심 장르 설정 회원에서 `StackOverflowError`(Exception이 아니라 못 잡힘) |
| 파생 getter | `isDeleted()`/`isFrozen()`/`acceptsOrderNotification()`/`getBirthDate()` 전부 `@JsonIgnore`(대응 필드 없어 역직렬화 시 `UnrecognizedPropertyException`) |
| 세대(generation) | 키 접두사 뒤 `{세대}`는 약관(consent) 문서 교체로 전체 캐시를 일괄 무효화할 때 쓰는 값([`CONSENT_HISTORY_FLOW.md`](./CONSENT_HISTORY_FLOW.md) 참고) — 이 필터·일반 로그인 경로는 세대 값을 신경 쓰지 않는다 |

**로그인 방식과 무관하게, 이후 모든 인증된 API 호출은 이 필터 하나를 통과한다.**

### 5-2. access 재발급 (`POST /api/v1/member/token/refresh`)

`TokenController` → `TokenRefreshService`. `FREE_PASS_PATH`에 등록 — 만료된 access밖에 없는 상태가 정상 호출 시나리오라 `JwtAuthFilter` 자체를 건너뛰고 이 엔드포인트가 refresh를 직접 검증한다.

```
POST /api/v1/member/token/refresh
  웹: refresh_token 쿠키   앱: body { refreshToken }
        │
        ▼
TokenRefreshService.reissueAccessToken(refreshToken)
  !validToken → 401 / isExpire → 401 / !isCategory(REFRESH) → 401
        │
        ▼
memberId = claims["id"]
!redisUserInfoService.isActiveSession(memberId, refreshToken)
  → 401 "세션이 만료/로그아웃/다른 기기 로그인으로 밀려남. 다시 로그인해주세요"
        │
        ▼
member = memberPort.findById(memberId).filter(!isDeleted) 없음 → 401 "존재하지 않는 회원입니다"
memberStatus != COMPLETE → MemberStatusMessages.resolve, BANNED만 403 나머지 401
        │
        ▼
newAccessToken = jwtUtility.genAccessToken(memberId)   ← refresh는 그대로(회전 없음, Redis 쓰기 없음)
        │
        ▼
웹 → 200, 헤더 Authorization(바디 없음)   앱 → 200, 바디 { accessToken }
```

실패는 전부 `RefreshTokenInvalidException`(기본 401, BANNED만 403) → `GlobalExceptionHandler`.

**관련 컴포넌트**
- `TokenRefreshService.reissueAccessToken` — refresh 검증 + 세션 생존 확인 + access 재발급

### 5-3. 회원 캐시 즉시 갱신 — `MemberCacheRefresher.refreshAfterCommit`

회원을 바꾸는 경로가 커밋 직후(afterCommit, 트랜잭션 밖이면 즉시) Redis 캐시를 outbox(CDC)를 거치지 않고 바로 최신 커밋 값으로 다시 쓴다 — 갱신 자체가 실패하면 캐시를 지워 다음 요청이 DB에서 다시 채우게 한다.

```
AdminService.changeMemberStatus / InquiryService.handleComplete(MEMBER_STATUS)
  / IdentityVerificationService.applyVerifiedIdentity / MemberService.updateMember / changeEmail
        │  (각자 @Transactional 안에서 호출)
        ▼
memberCacheRefresher.refreshAfterCommit(memberId)
        │
        ▼ afterCommit
새 읽기전용 트랜잭션에서 memberPort.findById(memberId) 재조회
  없음(하드 삭제 등) → evictMemberInfo   있음 → setRedisUserInfo(Member 원본 JSON)
```

> `OutboxEventType.MEMBER_UPDATE`(outbox→CDC→`RabbitMqManager`의 `evictMemberInfo`) 소비 경로는 코드상 남아 있지만, 현재 어떤 서비스도 이 타입을 발행하지 않는다 — 회원 캐시 갱신은 전부 위 직접 경로로 일원화되어 있다.

**관련 컴포넌트**
- `MemberCacheRefresher.refreshAfterCommit` — outbox를 거치지 않는 즉시 캐시 갱신(모든 회원 갱신 경로 공용)

## 6. 로그아웃 (`POST /api/v1/member/logout`)

`SecurityConfig.logout(...)`에 `CustomLogOutHandler`가 `LogoutSuccessHandler`로 등록(`AuthDocController.logout()`은 Swagger 문서화 전용).

```
POST /api/v1/member/logout
  웹: refresh_token 쿠키   앱: body { refreshToken }
        │
        ▼
deviceType = deviceTypeResolver.resolve(request)
refreshToken = extractRefreshToken(request, deviceType)
rejectReason(refreshToken, deviceType) != null?
  없음/비정상 서명/REFRESH 아님 → 400 "refresh 토큰이 없거나 유효하지 않습니다"
        │
        ▼
claims → memberId
redisUserInfoService.logOutSession(memberId, refreshToken)   ← 이 토큰이 가리키는 세션 하나만 FIFO 리스트에서 제거
  (세션 원소에 fcm 토큰이 같이 있었다면 그 소유권 역인덱스도 함께 정리 — FCM_TOKEN_SESSION_DEV.md)
refreshCookieSupport.clear(response)
SecurityContextHolder.clearContext()
        │
        ▼
200 "로그아웃 되었습니다"
```

| 결정 | 내용 |
|---|---|
| 로그아웃 범위 | 요청이 보낸 refresh 토큰이 가리키는 세션 하나뿐 — 다른 기기 세션은 유지 |
| access 토큰 | 블랙리스트 처리 안 함 — 만료 전까지 이론상 계속 인증 통과 가능(refresh 세션 부재는 재발급 시에만 영향) |
| 회원 정보 캐시 | 기기 공유 값이라 로그아웃해도 지우지 않음(탈퇴만 예외 — `logOutAllDevices`) |

### 6-1. FCM 연동

FCM 토큰 등록·로그아웃 시 정리·발송 대상 조회는 Redis 세션 리스트(`SessionEntry`) 기준 — [`FCM_TOKEN_SESSION_DEV.md`](./FCM_TOKEN_SESSION_DEV.md) 참고.

### 6-2. 알림 설정 3종

```
PATCH /api/v1/member/me  (null 필드는 기존 값 유지)
        │
        ▼
MemberService.updateMember
  orderNotificationEnabled / eventBenefitPushEnabled / emailNotificationEnabled 갱신
  memberCacheRefresher.refreshAfterCommit(memberId)
```

| 필드 | 기본값 | 발송 경로 |
|---|---|---|
| `orderNotificationEnabled` | true | 주문/티켓 FCM 푸시 — [`ALARM_HISTORY_FLOW_DEV.md`](./ALARM_HISTORY_FLOW_DEV.md) §1 |
| `eventBenefitPushEnabled` | true | 저장·조회만, 발송 경로 없음 |
| `emailNotificationEnabled` | true | 가입 반려 메일(`InquiryService.handleReject` → `MEMBER_REJECTED_MAIL` outbox) 등 정보성 메일 |

인증코드 메일(`EmailType.AUTH`)은 이 설정과 무관하게 항상 발송.

## 7. 휴면(FROZEN) 계정 해제 / 이메일 인증코드

로컬(§2)·OAuth2(§3/§4) 로그인 모두 FROZEN 회원이 시도하면 `mailService.sendFrozenAuthCode(email)`가 호출된다(발송 제한 적용).

```
FROZEN 회원 로그인 시도  또는  POST /api/v1/mail/send(회원이 FROZEN)
        │
        ▼
MailService.sendFrozenAuthCode(email)
  redisUserInfoService.issueFrozenAuthCode(email, code)   ← Lua 하나로 확인+발급
    ├─ 유효 코드(10분) 있음 / 1시간 내 5회 발급함 → 발급 안 함, 메일 미발송(응답은 정상)
    └─ 그 외 → 코드 저장(10분)+발송 횟수 +1 → FrozenAuthMailSend.sendMail
```

```
POST /api/v1/mail/send      { email }              → FROZEN이면 위 흐름, 그 외는 6자리 코드 발급(5분 TTL)+발송
POST /api/v1/mail/verify    { email, authCode }     → 일치 시 "이메일 인증 완료" 플래그(10분 TTL) — §1에서 소비
POST /api/v1/mail/unFrozen  { email, authCode }
        │
        ▼
EmailVerifiedAop(@EmailVerified(email="#email", authCode="#authCode"))
  checkAuthCodeAndMarkVerified(email, authCode)   ← Lua checkAuthCodeWithAttemptLimit
  ├─ 코드 없음 → IllegalArgumentException(만료/미존재)
  ├─ 1~4회째 불일치 → IllegalArgumentException("N회 남았습니다")
  └─ 5회째 → 코드·실패 횟수 삭제 + IllegalArgumentException(폐기)
        │
        ▼
MailService.unFrozenUser(email, authCode)  [@Transactional]
  memberStatus != FROZEN → RuntimeException
  memberStatusTransitionService.transition(member, UNFREEZE)
  memberCacheRefresher.refreshAfterCommit(member.getId())
```

**관련 컴포넌트**
- `MailService.sendRequestedAuthCode`/`sendFrozenAuthCode` — `/mail/send` 진입점과 동결 전용 제한 발송
- `RedisUserInfoService.issueFrozenAuthCode`/`checkAuthCodeAndMark` — 발급 제한, 검증+실패 폐기

## 8. 비밀번호 재설정 / 변경

### 8-1. 비로그인 재설정 (`POST /api/v1/member/password/reset`)

회원가입과 같은 발송·검증 엔드포인트(`/mail/send`→`/mail/verify`)를 재사용하되, 인증완료 플래그는 비밀번호 재설정 전용 네임스페이스(`passwordResetVerifiedKey`)로 분리된다.

```
[1] POST /api/v1/mail/send   { email }
[2] POST /api/v1/mail/verify { email, authCode, forPasswordReset: true }
      MailService.checkAuthCodeForPasswordReset
        FROZEN 회원 → AccessForbiddenException(403, 동결 해제 인증만 가능)
        │
        ▼
      checkAuthCodeAndMarkPasswordResetVerified  ← Lua 1회
        ├─ 일치 → 인증완료 플래그 세팅
        ├─ 불일치 1~4회 → IllegalArgumentException(남은 기회)
        └─ 5회 도달 → memberPort.freezeMemberByEmail(PASSWORD_RESET_FAILURE)
                        + redisUserInfoService.logOutAllDevices → AccountFrozenException(423)
[3] POST /api/v1/member/password/reset   { email, newPassword }
        │
        ▼
EmailVerifiedAop(@EmailVerified(passwordReset=true))
  checkAndDeletePasswordResetVerified(email) → false면 거부
        │
        ▼
┌─ MemberService.resetPassword  [@Transactional] ─────────────────────────┐
│ member.assertPasswordResettable()  ← 탈퇴/LOCAL아님/FROZEN 전부 여기서 거부 │
│ member.updatePassword(encode(newPassword))                               │
│ redisUserInfoService.logOutAllDevices(memberId)                          │
│ (캐시 즉시 갱신 호출 안 함 — password는 캐시가 안 읽는 필드)               │
└───────────────────────────────────────────────────────────────────────┘
```

### 8-2. 로그인 상태 비밀번호 변경 (`PATCH /api/v1/member/password`)

```
PATCH /api/v1/member/password { currentPassword, newPassword, refreshToken? }
        │
        ▼ JwtAuthFilter 통과 후
┌─ MemberService.changePassword(request, refreshToken)  [@Transactional] ───────────┐
│ member.assertPasswordChangeable()  ← LOCAL 아니면 거부                             │
│ 현재 비밀번호 불일치 → incrementPasswordChangeFailCount(memberId)                   │
│   ├─ 1~4회 → IllegalArgumentException(남은 횟수)                                   │
│   └─ 5회 → logOutSession(memberId, refreshToken)(이 기기만) + PasswordChangeLockedException(401) │
│ 일치 → resetPasswordChangeFailCount + updatePassword + logOutAllDevices(전체, 현재 포함) │
└─────────────────────────────────────────────────────────────────────────────────┘
        │
        ▼
MemberController.changePassword — PasswordChangeLockedException 잡으면 refresh 쿠키도 삭제 후 재throw
```

| | 비로그인 재설정(§8-1) | 로그인 변경(§8-2) |
|---|---|---|
| 본인 확인 | 이메일 인증코드 | JWT + 현재 비밀번호 |
| 실패 제한 | 인증코드 5회 실패 → 계정 동결(423) | 현재 비밀번호 5회 실패 → 그 기기만 로그아웃(401, data `PASSWORD_CHANGE_ATTEMPTS_EXCEEDED`) |
| 성공 후 | 모든 기기 로그아웃 | 모든 기기 로그아웃(현재 기기 포함) |

두 경로 모두 `memberCacheRefresher.refreshAfterCommit`을 호출하지 않는다 — password는 캐시가 읽지 않는 필드.

**관련 컴포넌트**
- `MemberService.resetPassword`/`changePassword` — 각 경로의 검증·비밀번호 갱신·세션 정리
- `MemberAdvanceRepository.freezeMemberByEmail` — 로그인 실패 동결과 공용(COMPLETE일 때만 FREEZE)

## 9. 회원 상태(MemberStatus)별 로그인 가능 여부

전이 규칙 상세는 [`MEMBER_STATUS_FSM.md`](./MEMBER_STATUS_FSM.md). 로그인 관점 요약:

| 상태 | 로컬 로그인(§2) | OAuth2(§3/§4) | JWT 인증(§5) |
|---|---|---|---|
| PENDING | 차단(401, MEMBER_PENDING) | 코드상 현재 생성 경로 없음(§1) | 403 |
| COMPLETE | 허용 | 허용 | 허용 |
| FROZEN | 차단+인증메일 발송(401) | 차단+인증메일 발송 | 403 |
| BANNED | 차단(403, MEMBER_BANNED) | ⚠ 명시적 분기 없음 — 로그인·토큰 발급 성공 | 403 |
| DELETED | `isDeleted()`에서 "존재하지 않는 회원"(401) | 동일 | "없는 회원입니다"(400) |

`checkAuth`(PortOne 본인인증, §10)는 로그인 후 호출하는 별개 API라 표에서 제외.

## 10. `checkAuth`(PortOne 본인인증)

```
POST /api/v1/member/auth/check  →  MemberService.checkAuth(request)   [트랜잭션 없음]
        │
        ├─ purpose == EMAIL_FIND(로그인 불필요)
        │     IdentityVerificationService.findEmailByIdentity(identityVerificationId)
        │       getAndDeleteEmailFindVerification(id) → false면 예외
        │       identityVerificationClient.fetch(id) → status!=VERIFIED면 예외
        │       CiHashUtil.hash(ci) → memberPort.findByCiHash → 없으면 NonMemberException
        │       return AuthCheckResponse(email)
        │
        ▼ purpose == IDENTITY(기본값)
member = securityMemberRead()  ← DB 재조회 없이 SecurityContext 값
null → UnauthorizedException
        │
        ▼
IdentityVerificationService.verifyIdentity(member, identityVerificationId)  [트랜잭션 없음]
  getAndDeleteIdentityVerification(memberId) → 없음/불일치 시 예외
  identityVerificationClient.fetch(id) → status!=VERIFIED 예외, verifiedCustomer==null이면 그대로 반환
  ciHash 있으면 memberPort.checkDuplicateCi(ciHash, memberId) → 중복 시 예외
  nameChanged 판단 → businessAuthReset / partnerContactSyncRequired 계산(DB 조회 없이 메모리상 적용)
        │
        ▼
┌─ IdentityVerificationService.applyVerifiedIdentity(member, businessAuthReset, partnerContactSyncRequired) [@Transactional] ─┐
│ memberPort.updateVerificationInfo(member)        ← 벌크 UPDATE                                                              │
│ memberPort.resetBusinessAuthCompleted(memberId)  (businessAuthReset일 때만 — 현재는 no-op)                                   │
│ outboxEventPublisher.publish(PLATFORM_PARTNER_CONTACT_SYNC)  (partnerContactSyncRequired일 때만)                            │
│ memberCacheRefresher.refreshAfterCommit(memberId)  ← §5-3, outbox 거치지 않는 즉시 갱신                                       │
└─────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────┘
        │
        ▼
return AuthCheckResponse.empty()
```

**관련 컴포넌트**
- `MemberService.checkAuth` — purpose 분기 진입점
- `IdentityVerificationService` — PortOne 조회/검증(트랜잭션 밖) + DB 반영(짧은 트랜잭션)
- `Member.updateVerificationInfo` — 실명·생년월일·성별·전화번호·ciHash 반영 + `authCheck=true`

## 11. Redis 키 정리 (`RedisUserInfoService`)

| 키 접두사 | 용도 | TTL |
|---|---|---|
| `member-info-key-{세대}-{id}` | 로그인 세션의 회원 정보 캐시(JSON), 기기 무관 공유. `{세대}`는 약관 문서 교체 시 일괄 무효화용([`CONSENT_HISTORY_FLOW.md`](./CONSENT_HISTORY_FLOW.md)) | 1일(로그인/갱신 시 세팅, 캐시 갱신 시 기존 TTL 유지) |
| `member-refresh-sessions-{id}` | 회원별 refresh 세션 FIFO 리스트(Redis List, 원소는 `SessionEntry` JSON = refreshToken+fcmToken+platform) | 30일(로그인마다 EXPIRE 갱신) |
| `fcm-token-owner-{token}` | FCM 토큰 → 현재 소유 memberId 역인덱스([`FCM_TOKEN_SESSION_DEV.md`](./FCM_TOKEN_SESSION_DEV.md)) | 30일 |
| `member-authcode-key-{email}` | 이메일 인증코드 | 5분(동결 코드는 10분) |
| `member-authcode-fail-{email}` | 인증코드 입력 실패 횟수 | 코드 남은 시간과 동일 |
| `member-frozen-authmail-count-{email}` | 동결 계정 인증메일 발송 횟수 | 1시간 |
| `member-password-reset-verified-{email}` | 비밀번호 재설정 전용 인증완료 플래그 | 10분 |
| `member-password-reset-fail-{email}` | 비밀번호 재설정 인증 실패 횟수 | 1시간 |
| `member-password-change-fail-{memberId}` | 로그인 상태 비밀번호 변경 실패 횟수 | 1시간 |
| `member-verified-email-{email}` | 회원가입/이메일변경 공용 인증완료 플래그 | 10분 |
| `member-login-fail-{email}` | 로그인 실패 횟수 | 1시간 |
| `member-identity-verify-{memberId}` | 본인인증(checkAuth) 진행 중 uuid | 10분 |
| `member-email-find-verify-{identityVerificationId}` | 이메일 찾기 진행 중 식별자 | 10분 |

| 결정 | 내용 |
|---|---|
| 기기 구분 | OS가 아니라 refresh 토큰 원문 — `member-refresh-sessions-{id}` 리스트 하나로 회원의 모든 세션을 추적 |
| 세션 등록(`setLoginUserInfo`) | `RPUSH`로 리스트 뒤에 추가 → `LTRIM key -MAX_LOGIN_SESSIONS -1`로 최근 3개만 유지(오래된 세션 자동 축출). 실행 전 `purgeExpiredSessions`로 이미 만료된 세션부터 제거 |
| 재발급 검증(`isActiveSession`) | `purgeExpiredSessions`가 돌려준(그 시점에 살아있는) 세션에 `contains`로 확인 |
| 로그아웃(`logOutSession`) | 요청 토큰 하나만 `LREM`으로 제거 |
| 탈퇴(`logOutAllDevices`) | `member-info-key-{세대}-{id}`·`member-refresh-sessions-{id}` 한 번에 `DEL` |
| 원자성 | `setLoginUserInfo`는 Lua 스크립트로 SET+RPUSH+LTRIM+EXPIRE를 한 번에 묶어 동시 로그인 경쟁을 방지. `logOutSession`/`logOutAllDevices`는 각각 단일 명령이라 Lua 불필요 |

## 12. 필터 체인 순서 (`SecurityConfig`)

```
1. MaintenanceFilter        (addFilterBefore LoginFilter — 점검 중이면 로그인 시도조차 가장 먼저 차단)
2. LoginFilter               (UsernamePasswordAuthenticationFilter 앞 — /api/v1/member/request/login 처리)
3. UsernamePasswordAuthenticationFilter 위치
4. JwtAuthFilter             (addFilterAfter UsernamePasswordAuthenticationFilter)
5. RateLimitFilter           (addFilterAfter JwtAuthFilter — 인증된 memberId 기준 rate limit 키)
```

OAuth2 리다이렉트 흐름(§3)의 `OAuth2AuthorizationRequestRedirectFilter`/`OAuth2LoginAuthenticationFilter`는 `security.oauth2Login(...)`으로 등록되는 Spring Security 표준 필터로 기본 위치(`UsernamePasswordAuthenticationFilter` 이전)에 자동 배치된다. 점검 모드 상세는 [`MAINTENANCE_MODE_FLOW.md`](./MAINTENANCE_MODE_FLOW.md).

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `app/.../security/filter/LoginFilter.java` | 로컬 로그인 필터(§2) |
| `app/.../security/filter/JwtAuthFilter.java` | 매 요청 JWT 검증(§5) |
| `app/.../security/filter/JwtAuthPathPolicy.java` | 인증 예외 경로 단일 소스 |
| `app/.../config/web/SecurityConfig.java` | 필터 체인·permitAll·oauth2Login 설정 |
| `app/.../config/web/ApiVersionPathConfig.java` | 전체 컨트롤러 `/api/v1` 접두사 일괄 적용 |
| `domain/.../security/service/CustomUserDetailService.java` | 로컬 로그인 상태별 인증 예외(§2) |
| `infra/.../security/service/CustomOAuth2Service.java` | google/kakao/naver 브라우저 리다이렉트(§3) |
| `infra/.../security/service/CustomOidcOAuth2Service.java` | apple OIDC 브라우저 리다이렉트(§3-2) |
| `app/.../security/handler/CustomOAuth2LoginSuccessHandler.java` | OAuth2 성공 처리·refresh_token 캡처(§3-3) |
| `app/.../security/handler/CustomOAuth2LoginFailer.java` | OAuth2 실패 처리 |
| `app/.../member/controller/SocialAuthController.java` | 클라이언트 SDK 토큰 로그인 진입점(§4) |
| `infra/.../member/service/SocialAuthService.java` | provider 토큰 검증/교환(§4) |
| `infra/.../security/service/KakaoAppTokenVerifier.java` | 카카오 access_token 발급 앱 검증(§4) |
| `infra/.../security/service/NaverTokenRefreshClient.java` | 네이버 refresh_token 갱신으로 access_token 재확인(§4) |
| `domain/.../member/service/SocialLoginMemberService.java` | SDK 로그인 DB 구간(§4) |
| `infra/.../security/service/GoogleTokenExchangeClient.java`, `AppleTokenExchangeClient.java` | 1회용 코드 → 토큰 교환(§4) |
| `domain/.../security/dtos/GoogleResponse.java` 등 `*Response.java` | provider 응답 어댑터 |
| `app/.../member/controller/TokenController.java` | access 재발급 엔드포인트(§5-2) |
| `domain/.../member/service/TokenRefreshService.java` | refresh 검증·재발급 로직(§5-2) |
| `app/.../security/handler/CustomLogOutHandler.java` | 로그아웃(§6) |
| `infra/.../redis/service/RedisUserInfoService.java` | 세션·인증코드 등 Redis 전담(§11) |
| `domain/.../member/port/MemberAuthStore.java` | Redis 세션 포트 + 한도 상수 |
| `domain/.../util/aop/EmailVerifiedAop.java` | 이메일 인증 확인 애스펙트(§1·§7·§8-1) |
| `domain/.../security/service/DeviceTypeResolver.java` | User-Agent → WEB/ANDROID/IOS 판별 |
| `common/.../util/jwt/RefreshCookieSupport.java` | refresh 쿠키 attach/clear/read |
| `common/.../util/jwt/JwtUtility.java` | 토큰 발급·파싱·만료 검증 |
| `domain/.../member/service/MemberService.java` | 회원가입·비밀번호 재설정/변경·checkAuth 진입점 |
| `domain/.../member/service/MemberCacheRefresher.java` | 회원 캐시 즉시 갱신(§5-3) |
| `domain/.../member/service/IdentityVerificationService.java` | PortOne 본인인증(§10) |
| `domain/.../mail/service/MailService.java` | 인증코드 발송/검증, 동결 해제(§7) |
| `domain/.../member/domain/entity/Member.java` | `assertSocialLoginAllowed`/`assertPasswordResettable`/`recordFreeze` 등 도메인 메서드 |
| `domain/.../member/service/MemberStatusTransitionService.java` | 회원 상태 FSM 실행 |
| `domain/.../inquiry/InquiryService.java` | `MEMBER_STATUS` 문의 승인/반려(§1, 현재 생성 경로 없음) |
| `common/.../exception/LoginFailureCode.java`, `NonMemberException.java`, `MailAuthError.java`, `RefreshTokenInvalidException.java`, `PasswordChangeLockedException.java`, `AccountFrozenException.java` | 로그인/토큰 관련 예외·코드 |
| `domain/.../genre/GenreAssociation.java` | `member`/`performance` 역참조 `@JsonIgnore`(§5-1 순환참조 방지) |

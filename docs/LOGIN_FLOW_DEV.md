# 로그인 전체 흐름

> 파일 위치: `docs/LOGIN_FLOW_DEV.md`
> 회원 상태(PENDING/COMPLETE/FROZEN/BANNED/DELETED) 전이 규칙은 [`MEMBER_STATUS_FSM.md`](./MEMBER_STATUS_FSM.md) 참고.

---

## 0. 로그인 방식 개요

| 방식 | 진입점 | 처리 주체 |
|---|---|---|
| 로컬(이메일/비밀번호) 로그인 | `POST /member/request/login` | `LoginFilter` (컨트롤러 도달 전 필터가 가로챔) |
| OAuth2 소셜 로그인 — 브라우저 리다이렉트 | `GET /oauth2/authorization/{google\|kakao\|naver\|apple}` | Spring Security `oauth2Login` (google/kakao/naver는 `CustomOAuth2Service`, apple은 OIDC라 `CustomOidcOAuth2Service` + `CustomOAuth2LoginSuccessHandler`) |
| OAuth2 소셜 로그인 — 클라이언트 SDK 토큰 | `POST /api/v1/member/oauth2/login` | `SocialAuthController` → `SocialAuthService` |
| 매 요청 인증(JWT 검증) | 모든 요청 | `JwtAuthFilter` |
| access 재발급 | `POST /api/v1/member/token/refresh` | `TokenController` → `TokenRefreshService` |
| 로그아웃 | `POST /member/logout` | `CustomLogOutHandler` |

세 로그인 방식 모두 최종적으로 같은 자체 JWT(`JwtUtility`)를 발급하고, 같은 Redis 세션 저장 방식
(`RedisUserInfoService.setLoginUserInfo`)을 공유한다 — 클라이언트 입장에서 이후 인증된 API 호출(`JwtAuthFilter`)은
로그인 방식과 무관하게 동일하다.

> **웹/앱 토큰 전송 방식**: 세 로그인 진입점(과 재발급 `TokenController`, 로그아웃
> `CustomLogOutHandler`) 전부 `DeviceTypeResolver` 하나로 웹/앱 여부를 판별해 토큰 전송 형식을 정한다.
> `DeviceTypeResolver`는 `User-Agent` 헤더 문자열에 "ios"/"android"가 포함되는지만 보고
> `UserLog.domain.DeviceType`(WEB/ANDROID/IOS)을 판별한다(앱이 "Multicket/1.0.0 (iOS)" 같은 자체
> 커스텀 UA를 보내므로 범용 UA 파서(ua_parser)는 필요 없어 의존성 자체를 제거했다) — 커스텀 헤더나
> 클라이언트가 직접 만드는 식별자는 전혀 쓰지 않는다
> (예전에는 `X-Device-Id` 헤더/`device_id` 쿠키로 클라이언트가 기기별 UUID를 발급해 보냈으나 폐지됨).
> - **웹**: access는 기존처럼 `Authorization` 응답 헤더, refresh는 `refresh_token` httpOnly 쿠키
>   (`RefreshCookieSupport`)로 내려간다. 응답 body에는 토큰이 들어가지 않는다(OAuth2 리다이렉트는
>   애초에 body가 없다).
> - **앱(Android/iOS)**: access·refresh 둘 다 JSON 응답 body에 담겨 내려간다(`accessToken`,
>   `refreshToken` 필드). 헤더/쿠키는 쓰지 않는다.
>
> **기기(멀티로그인) 구분은 더 이상 OS가 아니라 refresh 토큰 자체다(task.md 5번, §5-3, §6, §11).**
> 예전에는 Redis refresh 세션 키가 `memberId`+`DeviceType`이라 계정 하나가 WEB/ANDROID/IOS 각각
> 최대 하나씩만 세션을 가질 수 있었고(같은 OS에서 재로그인하면 이전 세션을 덮어씀), 예를 들어 같은
> 회원이 안드로이드 폰 두 대에 로그인하면 뒤에 로그인한 기기가 앞 기기를 강제 로그아웃시켰다. 지금은
> 회원별 refresh 세션을 FIFO 리스트(`member-refresh-sessions-{memberId}`)로 묶어 로그인마다 새
> 세션을 맨 뒤에 쌓고, 최대 `RedisUserInfoService.MAX_LOGIN_SESSIONS`(3)개를 넘기면 가장 오래된
> 세션이 자동으로 밀려난다 — OS 조합과 무관하게 "최근에 로그인한 기기 3개"가 살아있다.

---

## 1. 회원가입 (로컬 계정)

로컬 계정은 이메일 인증을 먼저 마쳐야 가입할 수 있다.

```
[1] POST /mail/send        { email }              → 인증코드 생성, Redis 5분 TTL 저장 + 메일 발송
[2] POST /mail/verify      { email, authCode }     → 코드 일치 시 Redis에 "이메일 인증 완료" 플래그 저장(10분 TTL)
[3] POST /api/v1/member/request/signUp   { email, nickName, password, ... }
        │
        ▼
EmailVerifiedAop  (@EmailVerified(email = "#request.email") — 트랜잭션 시작 전)
  redisUserInfoService.checkAndDeleteEmailVerified(email)   ← [2]의 플래그 원자적 조회+삭제
  └─ false → RuntimeException("이메일 인증이 되지않았습니다")
        │
        ▼  ── 여기서부터 MemberService.create @Transactional ──
memberAdvanceRepository.checkExist(email)          ← 이미 가입된 이메일이면 RuntimeException
        │
        ▼
emailDomain = email.split("@")[1]
passwordEncoder.encode(password)
        │
        ▼
EmailWhiteList.checkExist(emailDomain)
  │
  ├─ 화이트리스트 도메인 존재 → memberStatus = COMPLETE, emailWhiteList = 해당 값
  │      즉시 로그인 가능한 회원으로 저장
  │
  └─ IllegalArgumentException(화이트리스트 없음) → memberStatus = PENDING, emailWhiteList = NONE
         inquiryService.createWithWriter(..., InquiryType.MEMBER_STATUS, "CREATOR 가입 검증 요청")
         관리자 승인(MemberEvent.APPROVE) 전까지 로그인 불가 — §6 참고
```

**관련 컴포넌트**
- `EmailVerifiedAop` / `@EmailVerified` — 회원가입·이메일 변경·동결 해제가 공통으로 쓰는 이메일 인증 확인 애스펙트(트랜잭션보다 먼저 실행)
- `redisUserInfoService.checkAndDeleteEmailVerified` — [2]에서 저장한 "이메일 인증 완료" 플래그를
  원자적으로 조회+삭제(1회만 소비 가능)
- `EmailWhiteList` — 가입 이메일 도메인이 사전 등록된 도메인인지 판별해 즉시가입/승인대기를 가르는 값
- `InquiryService.createWithWriter` — 화이트리스트에 없는 도메인일 때 `MEMBER_STATUS` 문의를 자동 생성

---

## 2. 로컬 로그인 (`POST /member/request/login`)

`LoginFilter`(`UsernamePasswordAuthenticationFilter` 서브클래스)가 `SecurityConfig`에서
`UsernamePasswordAuthenticationFilter` 앞에 등록되어, 이 경로는 **컨트롤러에 도달하지 않는다**
(`AuthDocController.login()`은 Swagger 문서화 전용, 실제로는 호출되지 않음).

```
POST /member/request/login   { mail, password }
        │
        ▼
LoginFilter.attemptAuthentication
  요청 바디 → { mail, password } 파싱, request 속성에 loginEmail 저장(실패 시 사용)
        │
        ▼
authenticationManager.authenticate(UsernamePasswordAuthenticationToken(mail, password))
        │
        ▼
DaoAuthenticationProvider → CustomUserDetailService.loadUserByUsername(mail)
  ┌──────────────────────────────────────────────────────────────────────────────────────┐
  │ memberRepository.findByEmail(mail)                                                    │
  │   └─ 없음 / loginType != LOCAL                                                        │
  │       → NonMemberException("존재하지 않는 회원입니다", MEMBER_NOT_FOUND)                │
  │ isDeleted() → NonMemberException("존재하지 않는 회원입니다", MEMBER_NOT_FOUND)  (하드 삭제 대기) │
  │ memberStatus == PENDING                                                               │
  │   → NonMemberException("아직 처리 대기중인 회원입니다", MEMBER_PENDING)                  │
  │ memberStatus == FROZEN                                                                │
  │   → mailService.sendAuthCode(email, AUTH)  (§7 인증코드 발송)                          │
  │   → MailAuthError(FROZEN_MESSAGE, MEMBER_FROZEN)  ← "로그인 또는 비밀번호 재설정 실패로 동결..." │
  │ memberStatus == BANNED                                                                │
  │   → NonMemberException("정지된 회원입니다", MEMBER_BANNED)                              │
  │ memberStatus not in {PENDING, FROZEN, BANNED, COMPLETE} 이면서                          │
  │   redisUserInfoService.checkAndDeleteEmailVerified(email) == false                     │
  │   → mailService.sendAuthCode(...) + MailAuthError("이메일 인증부터...", EMAIL_NOT_VERIFIED) │
  │ 위를 모두 통과 → CustomUserDetail(member) 반환                                          │
  └──────────────────────────────────────────────────────────────────────────────────────┘
  (대문자로 쓴 이름은 LoginFailureCode enum 상수 — 생성자 2번째 인자로 실려, 아래
  unsuccessfulAuthentication이 응답 data에 그대로 옮겨 싣는다. §2-1 참고)
        │
        ▼  (BCrypt 비밀번호 대조는 DaoAuthenticationProvider가 수행)
        │
        ├─ [성공] LoginFilter.successfulAuthentication
        │     deviceType = deviceTypeResolver.resolve(request)   ← User-Agent로 WEB/ANDROID/IOS 판별
        │     redisUserInfoService.resetLoginFailCount(email)
        │     accessToken  = jwtUtility.genAccessToken(memberId)   (1일)
        │     refreshToken = jwtUtility.genRefreshToken(memberId)  (30일)
        │     redisUserInfoService.setLoginUserInfo(memberId, Member-JSON(엔티티 원본, §5-1 참고), refreshToken)
        │     memberRepository.updateLastLoginAt(memberId)
        │     웹  → 200, 헤더 Authorization: "Bearer {accessToken}" + Set-Cookie refresh_token (바디 없음)
        │     앱  → 200, 바디 { "accessToken", "refreshToken" } (헤더/쿠키 없음)
        │
        └─ [실패] LoginFilter.unsuccessfulAuthentication
              BadCredentialsException(비밀번호 불일치)
                │
                ▼
              redisUserInfoService.incrementLoginFailCount(email)  ← Lua, 최초 실패 시 TTL 1시간
                ├─ 반환 0 (5회 도달, 키는 이미 삭제됨)
                │     memberRepository.freezeMemberByEmail(email, LOGIN_FAILURE)   (FSM: COMPLETE → FROZEN, FREEZE)
                │       └─ member.recordFreeze(LOGIN_FAILURE)       (last_frozen_reason / last_frozen_at 기록)
                │     응답: 423 LOCKED "로그인 5회 실패로 계정이 동결되었습니다."  data: { remainingAttempts: 0 }
                │
                └─ 반환 1~4
                      응답: 400 "비밀번호 불일치-{5-count}회남았습니다"  data: { remainingAttempts: 5-count }
              그 외 AuthenticationException(NonMemberException/MailAuthError 등)
                응답: 401(MEMBER_BANNED만 403), 메시지는 위 CustomUserDetailService 예외 메시지 그대로
                + data에 LoginFailureCode
                (MEMBER_NOT_FOUND/MEMBER_PENDING/MEMBER_FROZEN/MEMBER_BANNED/EMAIL_NOT_VERIFIED, task.md 4-1)
```

**관련 컴포넌트**
- `LoginFilter` — `UsernamePasswordAuthenticationFilter` 서브클래스, 로컬 로그인 요청을 컨트롤러 대신
  가로채 처리
- `CustomUserDetailService.loadUserByUsername` — 이메일로 회원을 조회해 상태별(PENDING/FROZEN/BANNED/그 외)로
  다른 인증 예외를 던지는 인증 프로바이더 훅
- `redisUserInfoService.incrementLoginFailCount` — Lua 스크립트로 로그인 실패 횟수를 원자적으로 증가시키고
  5회째에 즉시 0을 반환해 동결 트리거 역할을 함
- `LoginFailureCode` — 401 응답 data에 실리는 실패 사유 코드 enum(§2-1)
- `Member.recordFreeze(FreezeReason)` — 마지막 동결 사유(LOGIN_FAILURE / PASSWORD_RESET_FAILURE / ADMIN)와 시각을 남기는 도메인 메서드

> **task.md 4-1 — NonMemberException/MailAuthError는 반드시 `AuthenticationException`을 상속해야 한다.**
> 한동안 이 둘이 순수 `RuntimeException`이었던 적이 있었는데, 그러면 `ProviderManager`/
> `AbstractAuthenticationProcessingFilter`가 이 예외를 `AuthenticationException`으로 인식하지 못해
> `unsuccessfulAuthentication`(로컬 로그인)도, `CustomOAuth2LoginFailer`(§3 브라우저 리다이렉트)도
> 호출되지 않고 필터 체인 밖으로 그대로 새어나가 500으로 떨어졌다 — 위 다이어그램이 설명하는 401
> 분기 자체가 동작하지 않았던 것이다. 지금은 둘 다 `AuthenticationException`을 상속하고, 로컬 로그인
> 실패 사유를 구분하는 `LoginFailureCode`(nullable — 로컬 로그인 경로에서만 값이 채워짐)를 선택적으로
> 들고 다닌다. 필터 체인 밖(`SocialAuthService` 등 일반 `@Service`/`@Controller` 흐름)에서 던져지는
> 경우는 이 변경과 무관하게 그대로 `GlobalExceptionHandler`(NonMemberException→404,
> MailAuthError→401)가 처리한다.

### 2-1. `LoginFilter.unsuccessfulAuthentication`이 401 응답 data에 코드를 싣는 방법

```
unsuccessfulAuthentication(request, response, failed: AuthenticationException)
  failed가 BadCredentialsException → 위 423/400 분기(변경 없음)
  그 외
    code = resolveLoginFailureCode(failed)
    httpStatus = code == "MEMBER_BANNED" ? 403 : 401   ← JwtAuthFilter/TokenRefreshService의
                                                           BANNED 처리와 상태코드를 맞춤
    sendErrorResponse(response, httpStatus, failed.getMessage(), code)

resolveLoginFailureCode(failed)
  failed instanceof NonMemberException nonMemberException && nonMemberException.getCode() != null
    → nonMemberException.getCode().name()   ("MEMBER_NOT_FOUND" 또는 "MEMBER_PENDING" 또는 "MEMBER_BANNED")
  failed instanceof MailAuthError mailAuthError && mailAuthError.getCode() != null
    → mailAuthError.getCode().name()        ("MEMBER_FROZEN" 또는 "EMAIL_NOT_VERIFIED")
  그 외(코드가 null인 경우 — 로컬 로그인 경로가 아닌 다른 곳에서 만들어진 인스턴스 등) → null

sendErrorResponse(response, httpStatus, message, code)
  code != null → ApiResponseUtil.FailApiResponse(message, code)   ← data에 code 문자열이 그대로 실림
  code == null → ApiResponseUtil.FailApiResponse(message)         ← data: null (423/400 분기는 { remainingAttempts }를 data로 실음)
  objectMapper로 직렬화해 응답
```

패턴 매칭(`instanceof ... && ... != null`)으로 구분하는 이유는 `NonMemberException`/`MailAuthError`가
로컬 로그인 전용이 아니라 여러 곳(§3 OAuth2, `SocialAuthService` 등)에서 공유되는 예외라 `code`가
없는 인스턴스도 이 필터를 거칠 수 있기 때문이다 — 그런 경우는 `data: null`로 떨어져 예전과 동일하게
동작한다.

이 필터의 에러 응답은 원래 `{"message":"..."}`를 문자열 포맷으로 직접 조립해 내려줬는데(다른 모든
응답의 `msg` 필드와 이름부터 어긋났고, 메시지에 `"`가 섞이면 JSON이 깨질 수 있었다), 지금은
`sendErrorResponse`가 `ApiResponseUtil`(다른 모든 에러 응답과 동일한 `msg`/`data` envelope)을
`objectMapper`로 직렬화해서 내려준다 — 423/400 분기를 포함해 이 필터가 만드는 모든 에러 응답이
공통으로 이 경로를 탄다.

---

## 3. OAuth2 소셜 로그인 — 브라우저 리다이렉트 (`GET /oauth2/authorization/{registrationId}`)

Spring Security의 표준 OAuth2 Authorization Code 흐름을 그대로 쓴다. `registrationId`는 `google`/`kakao`/`naver`/`apple`.
이 경로도 컨트롤러에 도달하지 않는다(`OAuth2AuthDocController`는 Swagger 문서화 전용). 아래 다이어그램은
google/kakao/naver(순수 OAuth2) 기준이며, apple만 다른 지점은 §3-2에 따로 정리했다.

```
GET /oauth2/authorization/{registrationId}
        │
        ▼  (Spring Security OAuth2AuthorizationRequestRedirectFilter)
브라우저를 provider 인증 화면으로 리다이렉트
        │
        ▼  (사용자 로그인/동의)
GET /login/oauth2/code/{registrationId}?code=...   ← provider → 백엔드 콜백 (프론트/API 소비자는 알 필요 없음)
        │
        ▼  (OAuth2LoginAuthenticationFilter)
authorization code → provider access token 교환 (Spring Security 내부)
        │
        ▼
CustomOAuth2Service.loadUser(userRequest)  extends DefaultOAuth2UserService
  super.loadUser(userRequest)  ← provider의 userinfo 엔드포인트 호출 (Spring Security가 처리)
        │
        ▼
createOAuth2Response(registrationId, userData)
  google → GoogleResponse(attributes)   { email, name, picture, sub }
  kakao  → KakaoResponse(attributes)    { kakao_account.{email, profile.{nickname, profile_image_url}, gender, birthday, birthyear}, id }
  naver  → NaverResponse(attributes)    { response.{email, nickname, profile_image, gender, birthday, birthyear, id} }
        │
        ▼
[1차] memberRepository.findByLoginTypeAndProviderId(response.getProvider(), response.getProviderId())
  ← 같은 provider의 동일 계정 여부를 이메일보다 먼저, 더 정확하게 식별(§3-1 참고)
        │
        ▼  [1차에서 못 찾았을 때만]
[2차] memberRepository.findByEmail(response.getEmail())
  │
  ├─ [존재]
  │     loginType == LOCAL           → NonMemberException("oauth2가 지원되지 않는회원입니다")
  │     isDeleted()                  → NonMemberException("탈퇴 처리 중인 계정입니다...")  (하드 삭제 후엔 신규 가입)
  │     memberStatus == FROZEN       → mailService.sendAuthCode(...) + MailAuthError(FROZEN_MESSAGE)
  │     그 외 → CustomOAuth2User(id, member, email) 반환
  │
  └─ [미존재] whenNotExistMember(response)
        Member.builder()
          .email(response.getEmail())
          .nickName(response.getNickName())
          .profileUrl(response.getProfileUrl())
          .providerId(response.getProviderId())
          .loginType(response.getProvider())
          .memberType(AUDIENCE)
          .emailWhiteList(NONE)
          .memberStatus(COMPLETE)
          .build()
        ※ year/month/day, gender는 의도적으로 채우지 않는다 — PortOne 본인인증(checkAuth, §9)이
          검증된 값으로 채우는 영역이라, provider 자기신고 값과 겹치지 않게 분리했다.
        memberRepository.saveMember(newMember)
        │
        ▼  CustomOAuth2User(newMember.id, newMember, email) 반환
        ▼
CustomOAuth2LoginSuccessHandler.onAuthenticationSuccess
  refreshToken = jwtUtility.genRefreshToken(id)
  memberRepository.updateLastLoginAt(id)
  redisUserInfoService.setLoginUserInfo(id, Member-JSON(엔티티 원본, §5-1 참고), refreshToken)
  captureProviderRefreshToken(authentication, id)   ← §3-3 참고, provider refresh_token 조건부 저장
  refreshCookieSupport.attach(response, refreshToken)   ← Set-Cookie refresh_token (§0) — 항상 웹이므로 무조건 쿠키
  response.sendRedirect("{oauth2.redirect-url}")   ← 쿼리스트링 없음, access는 여기서 발급·전달하지 않음
        │
        ▼  [실패 시] CustomOAuth2LoginFailer.onAuthenticationFailure
  MailAuthError / NonMemberException → 현재는 별도 리다이렉트 없이 조용히 반환(TODO, 프론트 스킴 리다이렉트 미구현)
  그 외 → 400 + ApiResponseUtil.FailApiResponse(message)
```

**관련 컴포넌트**
- `CustomOAuth2Service` — google/kakao/naver 공용 `OAuth2UserService` 구현체, provider 응답을 회원
  조회/생성으로 연결
- `CustomOAuth2LoginSuccessHandler` — 로그인 성공 시 JWT 발급·세션 저장·리다이렉트를 담당(§3-3의
  provider refresh_token 캡처도 여기서 호출)
- `GoogleResponse`/`KakaoResponse`/`NaverResponse` — provider별 사용자 정보 응답을 공통 인터페이스로
  감싸는 어댑터 DTO

`oauth2.redirect-url`은 프론트 콜백 주소(`application.yaml`)이며, 리다이렉트에는 refresh 쿠키만
실려 있다 — 프론트는 이 콜백 페이지에서 `POST /api/v1/member/token/refresh`(§5-3, 쿠키 포함 호출)를
호출해 `Authorization` 응답 헤더로 access를 받아야 한다.

### 3-1. 회원 조회를 1차(loginType+providerId)/2차(email) 두 단계로 나누는 이유

이메일만으로 조회하면 다음 두 가지가 뒤섞인다.

- provider가 이메일을 재사용 가능한 값으로 다루는 경우(예: 탈퇴 후 동일 이메일 재가입 등 provider 쪽 정책 변화),
  이메일만으로는 "같은 사람"인지 확신할 수 없다.
- 반대로 실제로는 같은 provider 계정인데 provider 응답의 이메일 표기가 달라지는 경우, 이메일 기준으로는
  다른 사람으로 오인해 신규 가입이 중복 생성될 수 있다.

`providerId`(구글 `sub`, 카카오 `id`, 네이버 `id`)는 provider가 계정에 부여하는 불변 식별자이므로,
`loginType`(어느 provider인지)과 묶어 먼저 조회하면 이메일보다 신뢰도 높게 "같은 provider 계정"을 식별할 수
있다. 1차에서 찾지 못했을 때만 2차로 이메일 조회를 수행해, 기존 로직(LOCAL 계정과의 충돌 감지 등)을 그대로
안전망으로 유지한다. `MemberRepository.findByLoginTypeAndProviderId`는
`029-add-member-login-type-provider-id-index.sql`이 추가한 `(login_type, provider_id)` 복합 인덱스를 탄다.

### 3-2. 애플(Apple)만 다른 점 — 별도 서비스 클래스 + `response_mode=form_post`

애플은 REST userinfo 엔드포인트가 없는 OIDC라 `CustomOAuth2Service`(구글/카카오/네이버, `DefaultOAuth2UserService`
서브클래스)를 그대로 쓰지 못하고 `CustomOidcOAuth2Service`(`OidcUserService` 서브클래스, `com.yeogong.demo.security.service`)로
별도 등록된다 — `loadUser`는 `super.loadUser()`가 돌려주는 id_token 클레임(`AppleResponse`)에서 바로 회원 정보를
얻고(REST 호출 없음), `resolveMember`/`createMember`는 `CustomOAuth2Service`와 동일한 로직을 의도적으로
중복 구현한다. 로그인 성공 이후(§3의 `CustomOAuth2LoginSuccessHandler`)는 google/kakao/naver와 완전히 공유한다.

애플은 `email`(또는 `name`) 스코프를 요청하면서 `response_mode=form_post`를 함께 보내지 않으면
`/auth/authorize` 단계에서 곧바로 `invalid_request`로 인가 요청 자체를 거부한다. 애플이 아닌 provider에는
없는 애플만의 요구사항이라, 기존 `DefaultOAuth2AuthorizationRequestResolver`(Spring Security 기본값)로는
브라우저 리다이렉트 애플 로그인이 인가 화면 진입 전 단계에서부터 실패했다. `name`을 제거한 이유는
별개로, 애플은 `name`도 email과 마찬가지로 최초 인가 시 단 한 번 form 파라미터로만 내려주고 id_token
클레임에는 절대 싣지 않는데(`AppleResponse.getNickName()`이 이미 랜덤 UUID를 반환하도록 되어 있어
받아도 저장할 곳이 없다), 그럴 바엔 스코프 자체를 요청하지 않는 쪽이 명확하다고 판단했다.

**관련 컴포넌트**
- `SecurityConfig.providerAwareAuthorizationRequestResolver()` — `DefaultOAuth2AuthorizationRequestResolver`(기준 경로
  `/api/v1/oauth2/authorization`)를 감싸 provider별 파라미터를 주입하는 커스텀 리졸버: apple → `response_mode=form_post`,
  google → `access_type=offline`, kakao/naver는 그대로 통과(`application-dev.yaml`의 apple registration
  scope는 `openid`/`email`만 유지)

이 resolver는 §3 다이어그램의 첫 단계, `GET /oauth2/authorization/{registrationId}`를
Spring Security의 `OAuth2AuthorizationRequestRedirectFilter`가 가로채는 바로 그 시점에 개입한다 —
이 필터가 요청마다 등록된 `OAuth2AuthorizationRequestResolver`를 호출해 `OAuth2AuthorizationRequest`를
만들고, 그 안의 `additionalParameters`가 그대로 provider로 보내는 인가 URL의 쿼리파라미터가 되기
때문이다. `providerAwareAuthorizationRequestResolver`는 이 시점에 apple 요청에만
`response_mode=form_post`를 끼워 넣어, 애플이 이후 콜백을 GET 쿼리스트링이 아니라
`application/x-www-form-urlencoded` POST 바디로 보내도록 만든다.

콜백을 받는 쪽(§3의 세 번째 단계, `OAuth2LoginAuthenticationFilter`, 대상 `/login/oauth2/code/{registrationId}`)은
그대로 둬도 된다 — 이 필터는 애초에 HTTP 메서드를 제한하지 않고 등록되어 GET이든 POST든 둘 다 받아들이고,
`HttpServletRequest#getParameter`도 GET 쿼리스트링과 POST form 바디를 동일한 API로 읽어주기 때문에
`code`/`state` 파라미터를 꺼내는 필터 내부 로직이 이미 프로토콜 차이를 몰라도 되게 설계돼 있다. 즉 이
두 가지(필터의 메서드 무제한 등록 + `getParameter`의 GET/POST 통합 처리)가 만나서, "인가 요청 시점에만
파라미터 하나를 주입"하는 것으로 충분해진다 — 콜백 수신 쪽(필터·컨트롤러)은 전혀 건드릴 필요가 없고,
`OAuth2AuthorizationRequestResolver` 한 곳만 감싸는 것으로 google/kakao/naver의 기존 인가 흐름에
부작용 없이 apple만 고칠 수 있었다.

### 3-3. provider refresh_token 캡처 — `Member.providerRefreshToken` 조건부 저장

`Member`에는 `providerId`만 있고 provider(구글/카카오/네이버/애플)의 refresh_token을 저장하는 곳이
원래 없었다. 탈퇴 시 provider unlink(`docs/ENTITY_DELETE_CASCADE.md` 1절의 "OAuth provider 연동
해제" 행 참고)에 이 값이 필요해 브라우저 리다이렉트 로그인 흐름에 캡처 지점을 추가했다.

```
CustomOAuth2LoginSuccessHandler.captureProviderRefreshToken(authentication, memberId)
        │
        ▼
authentication을 OAuth2AuthenticationToken으로 캐스팅
        │
        ▼
oAuth2AuthorizedClientService.loadAuthorizedClient(registrationId, principalName)
  ← Spring Security가 이 요청 안에서 authorization_code → token 교환을 이미 마치고 결과
    (OAuth2AuthorizedClient, refresh_token 포함)를 여기 저장해뒀다. SecurityConfig가
    authorizedClientRepository(...)를 커스터마이즈하지 않아 Spring Boot 기본값(principal name 기준
    in-memory OAuth2AuthorizedClientService)이 쓰이므로 STATELESS 세션 정책과 충돌하지 않는다.
        │
        ▼
authorizedClient.getRefreshToken() == null?
  ├─ true  → 아무 것도 하지 않음(신규 refresh_token 없음 — 구글의 "재동의 없는 재로그인" 등)
  └─ false → memberRepository.updateProviderRefreshToken(memberId, refreshToken)
               → Member.updateProviderRefreshToken()이 null/blank만 무시하는 조건부 갱신
                 (task.md 1번 — 새 값이 없다고 기존 저장값을 지우면 탈퇴 시 unlink에 쓸 토큰이 사라짐)
```

google/kakao/naver/apple(OIDC 포함) 4개 provider가 이 성공 핸들러 하나를 공유하므로 별도 분기 없이
전부 커버된다. 구글은 기본적으로 `access_type=offline` 없이는 refresh_token을 절대 내려주지
않는데, `SecurityConfig.providerAwareAuthorizationRequestResolver()`가 google 인가 요청에만 이
파라미터를 주입한다(apple 전용이던 §3-2의 리졸버를 일반화한 것). `prompt=consent`는 의도적으로
추가하지 않았다 — 매번 강제 재동의를 시키면 위 "재동의 없는 재로그인" 케이스 자체가 사라져 조건부
갱신 로직이 무의미해지고 UX만 나빠지기 때문이다.

암호화는 `phone_number`/`business_auth.account_number`와 동일한 `AttributeConverter`(AES-256-GCM)
패턴을 그대로 재사용한 `OAuthRefreshTokenConverter`가 담당한다(`045-add-provider-refresh-token-to-member.sql`).

같은 조건부 저장 로직(`Member.updateProviderRefreshToken`)은 §4의 클라이언트 SDK 토큰 로그인
흐름에서도 재사용된다.

---

## 4. OAuth2 소셜 로그인 — 클라이언트 SDK 토큰 방식 (`POST /api/v1/member/oauth2/login`)

앱/프론트가 provider SDK(Google Sign-In, Kakao SDK 등)로 **직접** 로그인해 provider 토큰을 이미 갖고 있는
경우를 위한 REST API다. §3(브라우저 리다이렉트)과 별개의 진입점이며, 필터가 아니라 컨트롤러가 직접 처리한다.

provider별로 `providerToken`에 실리는 값과 서버 처리가 다르다(task.md 4번) — 통일해서 순수
accessToken을 받는 게 아니라, 구글/애플은 **1회용 코드**를 받아 서버가 직접 토큰 엔드포인트로 교환한다.

| provider | 앱이 백엔드로 보내는 것 | 서버 처리 |
|---|---|---|
| 카카오 | access_token + refresh_token 그대로 | 바로 저장(교환 불필요) |
| 네이버 | access_token (+ 선택적으로 refresh_token) | 그대로 사용 |
| 구글 | `serverAuthCode`(Android SDK `requestServerAuthCode(SERVER_CLIENT_ID, true)`로 별도 요청 필요) | `GoogleTokenExchangeClient`가 `/token`으로 교환 → refresh_token 획득 |
| 애플 | `authorizationCode`(1회용) | `AppleTokenExchangeClient`가 `/auth/token`으로 교환 → refresh_token 획득 |

구글은 클라이언트 쪽에서 순수 accessToken이 아니라 **serverAuthCode를 보내도록 SDK 설정을 확인/수정**해야
이 표가 성립한다 — 서버는 SDK가 무엇을 보냈는지 검증할 방법이 없으므로, 이 계약은 프론트/앱과 맞춰야 한다.

```
POST /api/v1/member/oauth2/login   { provider, providerToken, providerRefreshToken? }
  [SecurityConfig.freePath + JwtAuthPathPolicy.FREE_PASS_PATH 둘 다에 등록 — 로그인 전 호출이라 JWT 불필요]
        │
        ▼
SocialAuthController.login — deviceType = deviceTypeResolver.resolve(httpRequest)   ← User-Agent로 판별
        │
        ▼
SocialAuthService.login(request)   [트랜잭션 없음]
                                   ← deviceType은 넘기지 않는다. 응답 웹/앱 분기는 이 서비스 호출 뒤
                                       컨트롤러가 직접 담당(아래 마지막 단계)
        │
        ▼
resolveProviderTokens(provider, providerToken, providerRefreshToken)
  ├─ KAKAO/NAVER → fetchKakaoAttributes/fetchNaverAttributes(providerToken)   ← 기존과 동일, 교환 없음
  │                 refreshTokenToStore = providerRefreshToken(요청에 실려온 값 그대로 통과)
  ├─ GOOGLE → googleTokenExchangeClient.exchange(providerToken)               ← POST https://oauth2.googleapis.com/token
  │            fetchGoogleAttributes(교환된 access_token)                     (§3과 동일 userinfo 엔드포인트 재사용)
  │            refreshTokenToStore = 교환 응답의 refresh_token
  │            실패 시 → SocialTokenExchangeException(§4-1)
  └─ APPLE → appleTokenExchangeClient.exchange(providerToken)                 ← POST https://appleid.apple.com/auth/token
             appleIdentityTokenVerifier.verify(교환 응답의 id_token)          (§3-3과 별개로 이 검증기 자체는 그대로 재사용 — 입력만 서버가 교환한 id_token으로 바뀜)
             refreshTokenToStore = 교환 응답의 refresh_token
             실패 시 → SocialTokenExchangeException(§4-1). authorizationCode는 1회용·5분 만료라
               이 클라이언트(그리고 호출부인 SocialAuthService)는 실패해도 자체 재시도를 하지 않는다
               — 재시도하면 이미 소비된 코드로 두 번째 호출이 반드시 실패한다.
        │
        ▼
attributes → GoogleResponse / KakaoResponse / NaverResponse / AppleResponse   (§3과 동일 DTO 재사용)
        │
        ▼
profile.getEmail() == null → NonMemberException("provider로부터 이메일 정보를 확인할 수 없습니다")
        │
        ▼
┌─ SocialLoginMemberService.resolveAndRecordLogin(profile, refreshTokenToStore)  [@Transactional] ──────┐
│ resolveMember(profile)                                                                                  │
│   [1차] findByLoginTypeAndProviderId(profile.getProvider(), profile.getProviderId())  (§3-1과 동일한 이유) │
│   [2차, 1차 미발견 시만] findByEmail(profile.getEmail())                                                │
│   존재 → validateExistingMember  (§3의 "존재" 분기와 동일한 LOCAL/deleted(→거부)/FROZEN 검증)          │
│   미존재 → createMember          (§3의 "미존재" 분기와 동일 — year/month/day/gender 미설정)               │
│ member.updateLastLoginAt()                                                                              │
│ member.updateProviderRefreshToken(refreshTokenToStore)  ← §3-3과 동일한 조건부 갱신(null/blank 무시)     │
└─────────────────────────────────────────────────────────────────────────────────────────────────────────┘
        │  (커밋 후)
        ▼
accessToken  = jwtUtility.genAccessToken(id)
refreshToken = jwtUtility.genRefreshToken(id)
redisUserInfoService.setLoginUserInfo(id, Member-JSON(엔티티 원본, §5-1 참고), refreshToken)
        │
        ▼  SocialAuthService는 항상 accessToken+refreshToken을 채워 반환 — 웹/앱 분기는 컨트롤러가 담당(§0)
        ▼
deviceType != WEB (컨트롤러가 이미 resolve해둔 값 재사용)
  ├─ [앱]  200 { accessToken, refreshToken, member: MemberResponse }
  └─ [웹]  헤더 Authorization: "Bearer {accessToken}" + Set-Cookie refresh_token
           200 { accessToken: null, refreshToken: null, member: MemberResponse }
```

**관련 컴포넌트**
- `SocialAuthService` — §3의 필터 기반 흐름과 별개로 컨트롤러가 직접 호출하는 SDK 토큰 로그인 서비스(provider 검증·JWT 발급·세션 캐싱, 트랜잭션 없음)
- `SocialLoginMemberService` — 회원 식별/생성/복구와 로그인 기록 갱신만 한 트랜잭션으로 처리하는 DB 구간 서비스
- `GoogleTokenExchangeClient`/`AppleTokenExchangeClient` — 구글/애플의 1회용 코드를 서버가 직접
  토큰 엔드포인트로 교환하는 클라이언트(§4-1의 실패 처리 포함)


### 4-1. 구글/애플 코드 교환 실패 응답 — `SocialTokenExchangeException`(task.md 4-2)

`GoogleTokenExchangeClient`/`AppleTokenExchangeClient`가 토큰 엔드포인트 호출에 실패하면
`NonMemberException`(404)이 아니라 `SocialTokenExchangeException`을 던진다 — 앱이 404를 "없는
리소스"로 해석해버려 재로그인 유도 UX와 연결이 안 되던 문제 때문이다.

| provider 응답 | 우리 응답 | 이유 |
|---|---|---|
| 4xx (예: `invalid_grant`) | 400 | 우리 쪽 요청 자체의 문제 — 코드가 잘못됐거나 이미 소비/만료됨 |
| 5xx / 응답을 못 읽음 | 502 | provider 쪽 문제 |

`GlobalExceptionHandler.handleSocialTokenExchangeException`이 provider가 내려준 원본 `error` 필드값
(예: `invalid_grant`)을 응답 body의 `data`와 서버 로그에 그대로 실어준다 — provider가 준 에러 문자열이
사람이 읽는 메시지에 섞여 들어가지 않고 그대로 진단에 쓸 수 있게 분리했다.

---

## 5. 매 요청 JWT 인증 (`JwtAuthFilter`)

`UsernamePasswordAuthenticationFilter` 뒤, `RateLimitFilter` 앞에 등록되어 `SecurityConfig.freePath`로
`permitAll()`된 경로를 포함해 **모든 요청**에 대해 실행된다. 경로 예외 규칙은 전부
`JwtAuthPathPolicy`(`security/filter/JwtAuthPathPolicy.java`) 한 곳에 모여 있고, Swagger 문서
생성기(`SwaggerConfig`)도 이 클래스를 참조해 필터 동작과 문서가 어긋나지 않게 한다. 세 가지 목록이 있다.

| 목록 | 의미 | 현재 값 |
|---|---|---|
| `FREE_PASS_PATH`(prefix 매칭) | `shouldNotFilter` — 필터 자체를 완전히 건너뜀 | `/swagger-ui`, `/v3/api-docs`, `/mail`, `/api/v1/performances/autoComplete`(국내/해외 통합 자동완성 — `/api/v1/overseas/performances/autoComplete`는 폐지됨), `/member/logout`, `/portone-webhook`, `/api/v1/member/oauth2/login`, `/api/v1/member/token/refresh`(§5-3 — 만료된 access밖에 없는 상태에서 호출되므로 이 필터의 검증 자체를 건너뛰고 `TokenController`가 자체적으로 refresh를 검증한다), `/webhooks/r2/object-event`, `/api/v1/member/request/signUp`, `/api/v1/member/password/reset`, `/keyword`, `/api/v1/logs`, `/notice/urgent`, `/notice/list`, `/notice/refund-policy`, `/app-version/current`, `/api/v1/fcm/token/valid` |
| `OPTIONAL_AUTH_PATH`(정확 일치 + 일부 정규식) | 토큰이 **없을 때만** 익명으로 통과(토큰이 있으면 여전히 검증). 비로그인 조회를 허용하면서, 로그인 상태면 `SecurityContext`를 채워 개인화 응답(예: 즐겨찾기 여부)에 쓸 수 있게 하기 위함. `/api/v1/member/auth/request`/`/auth/check`는 이유가 다르다 — `AuthPurpose.EMAIL_FIND`(§10-1)가 로그인 없이 호출돼야 해서다 | `/api/v1/member/auth/request`, `/api/v1/member/auth/check`, `/api/v1/performances`(목록), `/api/v1/performances/{숫자id}`(상세), `/api/v1/overseas/performances`(목록 전용 — 상세 조회는 화면 자체가 없어져 삭제됨, id 패턴 없음) |
| `AUTH_CHECK_EXEMPT_PATH`(정확 일치 + `DELETE /api/v1/member`) + `isOptionalAuthPath` 전체 | 본인인증(authCheck) 게이트만 면제 — JWT 자체는 여전히 필요 | `/api/v1/member/auth/request`, `/api/v1/member/auth/check`, `/api/v1/member/me`, `DELETE /api/v1/member`, 그리고 `OPTIONAL_AUTH_PATH`에 속한 모든 경로(공연 목록/상세 등) |

> ⚠ `isAuthCheckExempt()`는 `AUTH_CHECK_EXEMPT_PATH` 목록뿐 아니라 `isOptionalAuthPath()`도 함께
> 확인한다(task.md 1번). 그렇지 않으면 "로그인 자체가 선택인 경로"(`/api/v1/performances` 등)를 토큰
> 없이 호출하면 통과하는데, 본인인증을 아직 안 끝낸 회원이 같은 경로를 토큰을 들고 호출하면 428로
> 막히는 모순이 생긴다 — 토큰을 보낸 게 오히려 불리해지는 셈이다. `OPTIONAL_AUTH_PATH`에 새 경로를
> 추가하면 `AUTH_CHECK_EXEMPT_PATH`에 따로 추가하지 않아도 본인인증 게이트에서 자동으로 함께
> 면제된다.
>
> ⚠ `SecurityConfig.freePath`(인가 레벨 permitAll)와 `JwtAuthPathPolicy`의 위 목록들(필터 레벨)은
> **서로 다른 목록**이다. 인증 없이 호출 가능해야 하는 새 엔드포인트를 추가할 때는 양쪽 다 확인해야
> 한다 — 한쪽만 열면 막힌다: `freePath`에만 있으면 이 필터가 토큰 없음을 이유로 400을 던지고,
> `JwtAuthPathPolicy`에만 있으면 `authorizeHttpRequests().anyRequest().authenticated()`가(이 필터가
> SecurityContext를 채우지 않으니) 401로 막는다. 지금까지 실제로 어긋났던 구체적 사례들은
> `SecurityConfig.freePath` 배열의 각 엔트리 주석에 남아 있다.
>
> `FREE_PASS_PATH → freePath` 방향(필터는 건너뛰는데 인가가 막는 경우)은
> `SecurityConfigFreePathConsistencyTest`가 리플렉션으로 `freePath` 배열을 읽어 자동으로 검증한다.
> 반대 방향(`freePath`엔 있는데 `FREE_PASS_PATH`/`OPTIONAL_AUTH_PATH` 어디에도 없는 경우)은 아직
> 자동 검증이 없어 새 엔드포인트 추가 시 직접 확인해야 한다.

```
모든 요청
        │
        ▼
token = jwtUtility.getTokenFromHeader(Authorization 헤더)   ← "Bearer " 접두사 제거
        │
        ▼
token == null && JwtAuthPathPolicy.isOptionalAuthPath(uri) → 익명으로 filterChain 계속 진행
        │ (아니면 계속)
        ▼
token == null 이거나 !jwtUtility.validToken(token) → 400 "토큰이 없거나 유효하지 않는 토큰입니다"
        │
        ▼
!jwtUtility.isCategory(token, ACCESS) → 400 "access 토큰이 아닙니다"
  (task.md 8번 — access/refresh는 클레임 구조가 동일해서(id, exp만 다름) 이 체크가 없으면 refresh
   토큰을 그대로 Authorization 헤더에 넣어도 서명 검증만 통과하면 인증돼버린다)
        │
        ▼
jwtUtility.isExpire(token) → 401 "토큰이 만료되었습니다. /api/v1/member/token/refresh로 재발급받거나
  다시 로그인해주세요"
  (task.md 8번 — 예전에는 이 필터가 조용히 access를 재발급해줬지만(§5-2 옛 방식, 삭제됨) 지금은
   그러지 않는다. 애초에 이 필터는 access 토큰만 들고 있어 재발급에 필요한 refresh 토큰 값 자체를
   모른다 — memberId별 FIFO 세션 리스트(§0, §11)에서 "이 refresh 토큰이 아직 살아있는 세션인지"를
   확인하려면 refresh 토큰 원문이 필요하므로, 클라이언트가 §5-3의 재발급 엔드포인트를 refresh
   토큰과 함께 명시적으로 호출해야 한다)
        │
        ▼  [토큰 유효]
claims = jwtUtility.getClaims(token) → memberId = claims["id"]
        │
        ▼
getMemberInfo(memberId)   ← Redis 캐시 우선(히트 시 Member.class로 역직렬화), 없으면 DB 조회 후 캐시 세팅(§5-1)
  └─ 없음 / isDeleted() / 캐시 역직렬화 실패 → 400 "없는 회원입니다"
        │
        ▼
memberStatus != COMPLETE → 403, resolveMemberStatusMessage(status) + data에 memberStatus 그대로(task.md 4-1)
  PENDING → "계정이 처리 중입니다..."
  FROZEN  → "계정이 동결되었습니다..."
  BANNED  → "계정이 정지되었습니다..."
  기타(DELETED 등, 실제로는 위 isDeleted()에서 이미 걸러짐) → "계정 상태가 정상이 아닙니다..."
        │
        ▼
member.memberType != AUDIENCE && !member.authCheck && !JwtAuthPathPolicy.isAuthCheckExempt(uri, method) → 428 PRECONDITION_REQUIRED
  (관객은 authCheck 값은 유지하되 이 게이트를 적용하지 않는다 — 창작자/관리자(MASTER)만 대상)
  "본인인증이 필요합니다. 본인인증을 먼저 진행해주세요"   ← §10의 checkAuth(본인인증) 게이트
  isAuthCheckExempt(uri, method) 내부 판정 순서(OR 조건, 하나라도 true면 면제):
    1) AUTH_CHECK_EXEMPT_PATH에 uri가 정확히 일치하는가
    2) isOptionalAuthPath(uri)가 true인가   ← 로그인 자체가 선택인 경로는 본인인증도 요구하지 않음
       (예: /api/v1/performances, /api/v1/performances/{id} 등 — 토큰 없이도 통과하는 경로인데
        토큰을 보냈다고 428로 더 엄격하게 막으면 안 되므로, task.md 1번 수정으로 추가됨.
        OPTIONAL_AUTH_PATH에 새 경로를 추가하면 AUTH_CHECK_EXEMPT_PATH를 따로 안 건드려도
        이 2)번 조건으로 자동 면제된다)
    3) uri == "/api/v1/member" && method == DELETE 인가
        │
        ▼
SecurityContextHolder에 CustomUserDetail 기반 Authentication 세팅 → filterChain.doFilter 계속
```

**관련 컴포넌트**
- `JwtAuthFilter` — 모든 요청에서 실행되는 JWT 검증 필터, 토큰 유효성·회원 상태·본인인증 게이트를 순서대로 확인
- `JwtAuthPathPolicy` — 인증 예외 경로(`FREE_PASS_PATH`/`OPTIONAL_AUTH_PATH`/`AUTH_CHECK_EXEMPT_PATH`)를
  모아둔 단일 소스, Swagger 문서 생성기도 이 클래스를 참조
- `jwtUtility` — 토큰 발급·파싱·만료/카테고리(access/refresh) 검증을 담당하는 유틸리티

### 5-1. `member-info-key-{id}` 캐시 — 반드시 `Member` 엔티티 원본을 저장해야 하는 이유

```
getMemberInfo(memberId)
        │
        ▼
redisUserInfoService.getUserInfo(memberId)   ← GET member-info-key-{id}
  │
  ├─ [캐시 미스] memberRepository.findById(memberId)
  │       └─ 없음 / isDeleted() → Optional.empty() → 400 "없는 회원입니다"
  │       있음 → objectMapper.writeValueAsString(member) 로 캐시 세팅 후 반환   ← Member 원본 직렬화
  │
  └─ [캐시 히트] objectMapper.readValue(json, Member.class)   ← Member 원본으로 역직렬화 시도
          └─ JsonProcessingException → catch에서 그대로 Optional.empty() 반환(DB 폴백 없음!)
             → 400 "없는 회원입니다" (회원은 실제로 존재하는데도)
```

`JwtAuthFilter.getMemberInfo()`는 캐시 히트 시 저장된 JSON을 **`Member.class`로 직접 역직렬화**한다.
그래서 캐시를 쓰는 곳(`LoginFilter`, `SocialAuthService`, `CustomOAuth2LoginSuccessHandler`,
`MemberCacheRefresher`)이
캐시에 쓰는 값도 반드시 **`Member` 엔티티 원본**이어야 한다.

**과거 버그**: 이 네 곳이 전부 `MemberResponse`(컨트롤러 응답용 DTO — `id`가 없고 `genres`/`deleted`처럼
`Member`에는 없는 계산된 필드가 들어감)를 캐싱하고 있었다. 로그인 직후 캐시는 항상 방금 채워진
상태(=히트)이므로, **로그인한 모든 계정이 로그인 직후 첫 인증 요청마다** `Member.class` 역직렬화가
`UnrecognizedPropertyException`으로 실패 → catch에서 곧바로 `Optional.empty()`를 반환해버렸다(캐시
미스일 때만 타는 DB 폴백·캐시 재생성 경로는 여기서 전혀 실행되지 않는다) → "없는 회원입니다"로 막혔다.
네 곳 모두 `MemberResponse` 대신 `Member` 원본을 캐싱하도록 통일해 해결했다.

**연쇄 함정 — 순환참조**: `Member` 원본을 그대로 직렬화해도, 관심 장르를 설정한 회원(`genreAssociations`가
비어있지 않은 경우)은 또 다른 방식으로 깨진다.

```
Member.genreAssociations → GenreAssociation.member → (같은 Member 인스턴스) → genreAssociations → ...
```

`GenreAssociation.member`/`GenreAssociation.performance`(자식→부모 역참조)에 `@JsonIgnore`를 붙여
순환 고리를 끊었다. `Member.genreAssociations` 자체와 `GenreAssociation.genre`는 그대로 직렬화되므로
캐시에 필요한 정보 손실은 없다. `StackOverflowError`는 `Exception`이 아니라 `Error`라서
`catch (Exception e)`로 잡히지 않고 그대로 요청을 뚫고 나가는 특히 골치아픈 실패 모드였다.

**한 가지 더**: `Member.isDeleted()`는 `memberStatus`로부터 계산되는 파생 getter라 실제 필드/setter가
없다. Jackson이 `isXxx()` 네이밍만 보고 `"deleted"` JSON 프로퍼티로 직렬화는 하지만, 역직렬화할 대응
필드가 없어 위와 동일한 `UnrecognizedPropertyException`을 유발한다 — `@JsonIgnore`로 직렬화 대상에서
제외해뒀다.

**결론: 로그인 방식과 무관하게, 이후 모든 인증된 API 호출은 이 필터 하나를 통과한다.** 로컬/OAuth2 리다이렉트/
클라이언트 SDK 토큰 로그인이 만들어내는 JWT는 형식과 검증 방식이 동일하다.

### 5-2. (삭제됨) "조용한 재발급" — `JwtAuthFilter`가 만료 시 스스로 access를 재발급하던 옛 방식

task.md 8번 이전에는 access가 만료되면 `JwtAuthFilter`가 `redisUserInfoService.existRefreshToken
(memberId)`(refresh 존재 **여부**만 확인, 값 자체는 비교하지 않음)로 조용히 새 access를 발급해
응답 헤더에 실어주고 그 요청을 그대로 통과시켰다. 이 필터는 access 토큰만 들고 있고 refresh 토큰
원문은 알 수 없는데, `memberId`만으로 "재발급해도 되는가"를 판단하면 그 회원의 refresh 세션이
여러 개(멀티로그인, §0·§11)여도 "어느 세션에 대한 요청인지"를 구분할 방법이 없다 — 필터 내부에서
조용히 재발급하는 방식 자체가 성립하지 않는다. 지금은 §5 다이어그램대로 만료 시 그냥 401을
반환하고, 클라이언트가 refresh 토큰 원문을 들고 §5-3의 엔드포인트를 명시적으로 호출해야 한다.

### 5-3. access 재발급 (`POST /api/v1/member/token/refresh`)

`TokenController` → `TokenRefreshService`. `JwtAuthPathPolicy.FREE_PASS_PATH`에 등록돼 있다 —
호출 시점에는 만료된 access밖에 없는 게 정상이라 `JwtAuthFilter` 검증 자체를 건너뛰고, 이 엔드포인트가
refresh 토큰을 직접 검증한다.

```
POST /api/v1/member/token/refresh
  웹: refresh_token 쿠키에서 읽음 (body 불필요)
  앱: body { refreshToken }
        │
        ▼
deviceType = deviceTypeResolver.resolve(request)   ← User-Agent로 WEB/ANDROID/IOS 판별, 웹/앱 응답 분기용
        │
        ▼
TokenRefreshService.reissueAccessToken(refreshToken)
  !jwtUtility.validToken(refreshToken)               → 401 "유효하지 않은 refresh 토큰입니다..."
  jwtUtility.isExpire(refreshToken)                  → 401 "refresh 토큰이 만료되었습니다..."
  !jwtUtility.isCategory(refreshToken, REFRESH)      → 401 "refresh 토큰이 아닙니다" (access를 잘못 넣은 경우 등)
  claims = jwtUtility.getClaims(refreshToken) → memberId
  redisUserInfoService.isActiveSession(memberId, refreshToken)
    │  ← 그 회원의 refresh 세션 FIFO 리스트(§0·§11)에 이 토큰이 아직 들어있는지만 확인한다.
    │    OS 구분이 없어졌으므로 "저장된 값과 일치"가 아니라 "리스트에 존재"로 검사 방식 자체가 바뀌었다.
    └─ false → 401 "세션이 만료되었거나, 로그아웃되었거나, 다른 기기에서 로그인하여 최대 동시
       로그인 기기 수(3대)를 초과해 로그아웃된 기기입니다..."
       (원인과 무관하게 클라이언트가 할 일은 재로그인뿐이라 예외 타입/상태코드는 하나로 묶되,
        메시지에는 있을 수 있는 원인을 짧게 다 나열해 "로그아웃한 적 없는데 로그인이 풀렸다"는
        오해를 줄인다)
  memberRepository.findById(memberId) 없음/isDeleted() → 401 "존재하지 않는 회원입니다"
  memberStatus != COMPLETE                            → MemberStatusMessages.resolve(status)와 함께
        BANNED → 403 (JwtAuthFilter/LoginFilter의 BANNED 처리와 상태코드를 맞춤)
        그 외(PENDING/FROZEN 등) → 401
        │
        ▼  [전부 통과]
newAccessToken = jwtUtility.genAccessToken(memberId)   ← refresh는 그대로 둔다(회전 없음 — task.md 8번 결정)
        │
        ▼
웹 → 200, 헤더 Authorization: "Bearer {newAccessToken}" (바디 없음)
앱 → 200, 바디 { accessToken: newAccessToken }
```

실패는 전부 `RefreshTokenInvalidException` → `GlobalExceptionHandler`가 `e.getHttpStatus()`(기본 401,
BANNED만 403 — 예외 생성 시점에 실어 보냄)로 응답한다. "이 응답을 받으면 재로그인해야 한다"는 신호는
클라이언트가 원인과 무관하게 단일하게 처리할 수 있지만, BANNED만은 JwtAuthFilter/LoginFilter와
상태코드를 맞추기 위해 예외적으로 403이다.

refresh는 **고정**이다 — access를 재발급해도 refresh 자체는 회전(rotate)하지 않고 로그인 시점에 발급된
값이 30일 그대로 유지된다(task.md 8번 결정: 구현 단순성 우선, 유출 시 위험 기간은 최대 30일). 즉
`reissueAccessToken` 성공 경로에는 Redis 쓰기가 전혀 없다.

---

### 5-4. 회원 상태 변경 시 `member-info-key-{id}` 캐시 갱신

```
PATCH 관리자 회원 상태 변경 / 문의 처리(가입 승인·반려)
        │
        ▼
┌─ AdminService.changeMemberStatus(request)  /  InquiryService.updateInquiry(id, request)  [@Transactional] ─┐
│   MemberStatusTransitionService.transition(member, event)   (반려는 memberAdvanceRepository.delete)        │
│   OutboxEventPublisher.publish(MEMBER_UPDATE, MemberUpdateEvent(memberId))                                 │
└────────────────────────────────────────────────────────────────────────────────────────────────────────────┘
        │
        ▼  (커밋 → 폴링 → RabbitMQ outbox.MEMBER 큐, OUTBOX_CDC_FLOW_DEV.md 참고)
RabbitMqManager.processByType → case MEMBER_UPDATE → redisUserInfoService.evictMemberInfo(memberId)
  └─ 다음 인증 요청에서 JwtAuthFilter.getMemberInfo가 DB의 커밋된 회원으로 캐시를 다시 채움
```

**관련 컴포넌트**
- `AdminService.changeMemberStatus` — 관리자가 지정한 이벤트로 회원 상태를 전이하고 `MEMBER_UPDATE`를 적재
- `InquiryService.updateInquiry` — `MEMBER_STATUS` 문의 승인(상태 전이)·반려(하드 삭제) 후 `MEMBER_UPDATE`를 적재
- `RedisUserInfoService.evictMemberInfo` — 회원 캐시를 지움(다시 채우는 건 `JwtAuthFilter`)

## 6. 로그아웃 (`POST /member/logout`)

`SecurityConfig.logout(...)`에 `CustomLogOutHandler`가 `LogoutSuccessHandler`로 등록되어 있다
(`AuthDocController.logout()`은 Swagger 문서화 전용).

```
POST /member/logout
  웹: refresh_token 쿠키에서 읽음 (body 불필요)
  앱: body { refreshToken }
        │
        ▼
deviceType = deviceTypeResolver.resolve(request)   ← User-Agent로 WEB/ANDROID/IOS 판별
                                                       (쿠키/body 중 어느 쪽에서 읽을지에만 씀)
refreshToken = extractRefreshToken(request, deviceType)
  └─ 없음 → 400 "refresh 토큰이 없거나 유효하지 않습니다"
        │
        ▼
!jwtUtility.validToken(refreshToken) || !jwtUtility.isCategory(refreshToken, REFRESH)
  └─ true → 400 "refresh 토큰이 없거나 유효하지 않습니다"
        │
        ▼
claims = jwtUtility.getClaims(refreshToken) → memberId
redisUserInfoService.logOutSession(memberId, refreshToken)   ← 이 refresh 토큰이 가리키는 세션 하나만
                                                                 FIFO 리스트에서 제거(§11). 그 세션에
                                                                 fcm 토큰이 붙어 있었다면 함께 정리된다
                                                                 (FCM_TOKEN_SESSION_DEV.md §4)
refreshCookieSupport.clear(response)                          ← Set-Cookie refresh_token=; Max-Age=0 (앱이어도 무해해서 항상 클리어)
SecurityContextHolder.clearContext()
        │
        ▼
200 { "로그아웃 되었습니다" }
```

**로그아웃 범위는 요청이 보낸 refresh 토큰이 가리키는 세션 하나뿐이다**(multilogin 3번) — 같은
계정으로 다른 기기에 로그인 중이면 그 세션들은 그대로 유지된다. 기기 구분이 OS가 아니라 토큰 자체이므로
(§0·§11), access 토큰이 아니라 **refresh 토큰을 입력으로 받아야** 어느 세션인지 특정할 수 있다 —
`/api/v1/member/token/refresh`(§5-3)와 동일하게 웹은 쿠키, 앱은 body에서 읽는다. **FCM 토큰 정리는
더 이상 별도 호출이 아니다** — `SessionEntry`가 fcm 토큰을 세션 원소 안에 함께 담고 있어서
(`FCM_TOKEN_SESSION_DEV.md`), `logOutSession`이 세션 원소를 지우는 것만으로 그 기기에 등록된 fcm
토큰까지 함께 정리된다. `CustomLogOutHandler`는 이제 `FcmService`를 아예 의존하지 않는다. 회원 정보 캐시(`member-info-key-{id}`)는 기기와 무관하게
공유되므로 로그아웃해도 지우지 않는다(다른
세션이 여전히 쓸 수 있어서). 계정 전체가 사라지는 회원 탈퇴만 예외적으로 모든 세션을 한 번에 지운다
(`RedisUserInfoService.logOutAllDevices`, §11).

액세스 토큰 자체는 블랙리스트 처리하지 않는다 — Redis의 refresh 세션만 지우므로, 만료 전까지는 이론상
같은 액세스 토큰으로 계속 인증에 통과할 수 있다(§5에서 refresh 세션 부재는 "만료 후 재발급 불가"에만
영향).

---

### 6-1. FCM 토큰과 로그인 세션 연동

FCM 토큰 등록·로그아웃 시 정리·발송 대상 조회는 Redis 세션 리스트(`SessionEntry`) 기준으로 동작한다 —
흐름은 [`FCM_TOKEN_SESSION_DEV.md`](./FCM_TOKEN_SESSION_DEV.md) 참고. 주문 알림 수신 동의 게이트는 아래 §6-2.

---

### 6-2. 알림 설정 3종(주문 알림 / 이벤트·혜택 푸시 / 이메일 알림)


```
PATCH /api/v1/member/me  (MemberUpdateRequest — null인 필드는 기존 값 유지)
        │
        ▼
MemberService.updateMember(...)
  ├─ orderNotificationEnabled   → Member.orderNotificationEnabled   (주문/티켓 FCM 푸시)
  ├─ eventBenefitPushEnabled    → Member.eventBenefitPushEnabled    (저장·조회만, 발송 경로 없음)
  └─ emailNotificationEnabled   → Member.emailNotificationEnabled   (정보성 메일)

[주문 FCM 발송]  RabbitMqManager.processByType(TICKET_NOTIFICATION)
        │
        ▼
FcmNotificationSender.sendTicketNotificationsFromMq(events)
  └─ MemberService.findOrderNotificationEnabledMemberIds(...) 에 없는 회원 → 발송 제외

[가입 반려 메일]  InquiryService.handleReject()
        │  삭제 직전 member.getEmailNotificationEnabled() 를 읽어 이벤트에 boolean으로 담음
        ▼
OutboxEventPublisher → MEMBER_REJECTED_MAIL → RabbitMqManager.processByType
  ├─ emailNotificationEnabled == false → 메일 생략(로그만)
  └─ true → MailService.sendMemberRejectMail(...)
```

- 인증코드 메일(`EmailType.AUTH` — 가입/동결 해제/비밀번호 재설정)은 이 설정과 무관하게 항상 발송한다.
- 신고 처리 결과·창작자 통지 메일은 제거돼 더 이상 없다(`docs/REPORT_FLOW_DEV.md`).

**관련 컴포넌트**
- `Member` — 세 알림 토글 컬럼(`order_notification_enabled`/`event_benefit_push_enabled`/`email_notification_enabled`) 보유
- `MemberUpdateRequest`/`MemberResponse` — 세 토글 필드 입출력
- `MemberService.findOrderNotificationEnabledMemberIds` — FCM 발송 대상 필터
- `MemberRejectedMailEvent` — 반려 메일 outbox 페이로드(삭제 전 읽은 `emailNotificationEnabled` 포함)
- `RabbitMqManager.processByType` — `MEMBER_REJECTED_MAIL` 소비 시 수신 설정 확인 후 발송

---

## 7. 휴면(FROZEN) 계정 해제 / 이메일 인증코드

로컬 로그인(§2)과 OAuth2 로그인(§3, SDK 토큰 방식 포함) 모두, FROZEN 상태 회원이 로그인을 시도하면
`mailService.sendFrozenAuthCode(email)`가 호출된다(발송 제한 적용).

```
FROZEN 회원 로그인 시도  또는  POST /mail/send { email } (회원이 FROZEN일 때)
        │
        ▼
MailService.sendFrozenAuthCode(email)
  redisUserInfoService.issueFrozenAuthCode(email, code)   ← Lua 하나로 확인+발급
    ├─ 유효한 코드(10분 TTL) 있음          → 발급 안 함, 메일 미발송 (응답은 그대로 정상)
    ├─ 1시간 안에 5회 발급함               → 발급 안 함, 메일 미발송 (응답은 그대로 정상)
    └─ 그 외 → 코드 저장(10분) + 발송 횟수 +1 + 실패 횟수 초기화
          FrozenAuthMailSend.sendMail(email, code)
```

```
POST /mail/send      { email }              → FROZEN 회원이면 위 흐름, 그 외는 인증코드 생성(6자리), Redis 5분 TTL 저장 + 메일 발송
POST /mail/verify     { email, authCode }    → 코드 일치 시 Redis "이메일 인증 완료" 플래그 저장(10분 TTL) — 회원가입(§1)에 사용
POST /mail/unFrozen   { email, authCode }
        │
        ▼
EmailVerifiedAop  (@EmailVerified(email = "#email", authCode = "#authCode") — 트랜잭션 시작 전)
  redisUserInfoService.checkAuthCodeAndMarkVerified(email, authCode)   ← Lua checkAuthCodeWithAttemptLimit
  ├─ 코드 없음(만료/폐기)  → IllegalArgumentException("인증코드가 만료되었거나 존재하지 않습니다...")
  ├─ 불일치 1~4회째       → IllegalArgumentException("인증코드가 올바르지 않습니다. N회 남았습니다.")
  └─ 불일치 5회째         → 코드·실패 횟수 삭제 + IllegalArgumentException("...코드가 폐기되었습니다...")
        │
        ▼
MailService.unFrozenUser(email, authCode)  [@Transactional]
  └─ memberStatus != FROZEN → RuntimeException("정지(FROZEN) 상태의 계정만 해제할 수 있습니다")
  MemberStatusTransitionService.transition(member, UNFREEZE) + MEMBER_UPDATE outbox 적재
```

`/mail/send`와 `/mail/verify`는 범용 인증코드 검증(회원가입에도 재사용)이고, `/mail/unFrozen`은
FROZEN 해제 전용 엔드포인트로 별도 상태 검증 + FSM 전이가 추가된다. 입력 실패 5회 시 코드 폐기는 `/mail/verify`(가입)와
`/mail/unFrozen`이 같은 코드 기준으로 함께 센다. 비밀번호 재설정 인증(`forPasswordReset=true`)은 §8의 동결 규칙을 따른다.

**관련 컴포넌트**
- `MailService.sendRequestedAuthCode` — `/mail/send` 진입점, FROZEN 회원이면 제한 발송으로 보냄
- `MailService.sendFrozenAuthCode` — 동결 계정 인증코드 제한 발송
- `RedisUserInfoService.issueFrozenAuthCode` — 유효 코드·시간당 횟수 확인과 코드 저장을 원자적으로 처리
- `RedisUserInfoService.checkAuthCodeAndMark` — 인증코드 검증 + 5회 실패 시 코드 폐기
- `FrozenAuthMailSend` — 코드 저장 없이 메일만 보내는 `EmailType.FROZEN_AUTH` 발송기

---

## 8. 비밀번호 재설정 (`POST /api/v1/member/password/reset`)

회원가입(§1)과 같은 인증코드 발송·검증 엔드포인트(`/mail/send` → `/mail/verify`)를 재사용하지만,
검증 결과로 세워지는 "인증 완료" 플래그는 공유하지 않는다 — `/mail/verify`를
`forPasswordReset=true`로 호출하면 회원가입/이메일 변경이 보는 플래그(`verifiedEmailKey`)가 아니라
비밀번호 재설정 전용 플래그(`passwordResetVerifiedKey`)가 세워져, 다른 목적으로 받은 인증 완료
상태로 비밀번호를 바꿀 수 없다. 서버가 임시 비밀번호를 생성해 메일로 보내던 예전 방식과 달리,
인증을 마친 사용자가 새 비밀번호를 직접 입력해 그 자리에서 저장한다.

```
[1] POST /mail/send        { email }                                    → 인증코드 생성, Redis 5분 TTL 저장 + 메일 발송
[2] POST /mail/verify      { email, authCode, forPasswordReset: true }  → 코드 일치 시 Redis에 "비밀번호 재설정 전용 인증완료" 플래그 저장(10분 TTL)
      MailService.checkAuthCodeForPasswordReset
        └─ 회원이 FROZEN → AccessForbiddenException (403, 동결 해제 인증만 가능) — 일반 /mail/verify(checkAuthCode)도 동일
        │
        ▼
      RedisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified  ← Lua 1회(checkPasswordResetAuthCode)로 원자 처리
        ├─ 코드 일치 → 인증코드·카운터 삭제 + 인증완료 플래그 세팅 → 0
        ├─ 불일치 → 실패 카운터(member-password-reset-fail-{email}) +1(첫 실패 시 TTL 1시간) → 1~4
        │     └─ MailService: IllegalArgumentException (400, "남은 기회 N회")
        └─ 불일치 + 5회 도달 → 인증코드·인증완료 플래그·카운터 전부 삭제 → -1
              └─ MailService: MemberAdvanceRepository.freezeMemberByEmail(email, PASSWORD_RESET_FAILURE)  (COMPLETE일 때만 FROZEN,
                 동결 시 redisUserInfoService.logOutAllDevices로 모든 기기 세션도 삭제)
                 → AccountFrozenException (423)   ← 동결 해제는 POST /mail/unFrozen
[3] POST /api/v1/member/password/reset   { email, newPassword }
        │
        ▼
EmailVerifiedAop  (@EmailVerified(email = "#request.email", passwordReset = true) — 트랜잭션 시작 전)
  redisUserInfoService.checkAndDeletePasswordResetVerified(email)   ← [2]의 전용 플래그 원자적 조회+삭제
  └─ false → RuntimeException("이메일 인증이 되지않았습니다")
        │
        ▼
┌─ MemberService.resetPassword(request)  [@Transactional] ──────────────────────┐
│   memberAdvanceRepository.findByEmail(email)                                   │
│     └─ 없음 → RuntimeException("존재하지 않는 회원")                            │
│   member.isDeleted() || loginType != LOCAL                                     │
│     └─ RuntimeException("비밀번호 재설정이 불가능한 계정입니다")                 │
│   memberStatus == FROZEN → AccessForbiddenException (403)                      │
│   member.updatePassword(passwordEncoder.encode(newPassword))                   │
│   redisUserInfoService.logOutAllDevices(memberId)  ← 모든 기기 세션 삭제        │
│   (캐시 즉시 갱신 미호출 — password는 Redis 회원 정보 캐시가 읽지 않는 필드)      │
└──────────────────────────────────────────────────────────────────────────────┘
```

### 8-2. 로그인 상태 비밀번호 변경 (`PATCH /api/v1/member/password`)

```
PATCH /api/v1/member/password   { currentPassword, newPassword, refreshToken? }   Authorization: Bearer {access}
        │
        ▼
JwtAuthFilter
  ├─ 토큰 무효/만료            → 400 / 401
  ├─ memberStatus != COMPLETE  → 403 (data = MemberStatus)
  └─ 창작자/관리자 본인인증 전   → 428
        │
        ▼
MemberController.changePassword  — refreshToken: body 값(앱) 없으면 refresh 쿠키(웹)
        │
        ▼
┌─ MemberService.changePassword(request, refreshToken)  [@Transactional] ───────────────────┐
│   memberAdvanceRepository.findById(securityMemberRead().getId())                            │
│   loginType != LOCAL → IllegalArgumentException (400)                                       │
│   현재 비밀번호 불일치 → redisUserInfoService.incrementPasswordChangeFailCount(memberId) (1시간) │
│     ├─ 1~4회째 → IllegalArgumentException (400, "...N회 남았습니다")                          │
│     └─ 5회째   → redisUserInfoService.logOutSession(memberId, refreshToken) ← 이 기기만, 동결 없음 │
│                  PasswordChangeLockedException (401, data PASSWORD_CHANGE_ATTEMPTS_EXCEEDED) │
│                  + MemberController가 refresh 쿠키 삭제                                       │
│   일치 → resetPasswordChangeFailCount + member.updatePassword(encode(newPassword))           │
│          redisUserInfoService.logOutAllDevices(memberId)  ← 현재 기기 포함 전체 세션 삭제        │
└─────────────────────────────────────────────────────────────────────────────────────────────┘
        │
        ▼
200 → 클라이언트는 토큰을 지우고 로그인 화면으로 이동
```

| | 비로그인 재설정(§8) | 로그인 변경(§8-2) |
|---|---|---|
| 본인 확인 | 이메일 인증코드(`/mail/send` → `/mail/verify`) | JWT + 현재 비밀번호 |
| 호출 수 | 3회 | 1회 |
| 실패 제한 | 인증코드 5회 실패 시 동결(423) | 현재 비밀번호 5회 실패 시 그 기기만 로그아웃(401) |
| 성공 후 | 모든 기기 로그아웃 | 모든 기기 로그아웃(현재 기기 포함) |

두 경로 모두 `MemberCacheRefresher.refreshAfterCommit`을 호출하지 않는다 — password는 Redis 회원 정보 캐시가
읽지 않는 필드다(다른 회원 정보 변경 API는 커밋 직후 이걸로 캐시를 갱신한다 — §updateMember/changeEmail 참고).

**관련 컴포넌트**
- `EmailVerifiedAop` / `@EmailVerified(passwordReset = ...)` — 회원가입·이메일 변경·동결 해제와
  공통으로 쓰는 이메일 인증 확인 애스펙트(트랜잭션보다 먼저 실행). `passwordReset=true`일 때만
  비밀번호 재설정 전용 플래그를 본다
- `redisUserInfoService.checkAndDeletePasswordResetVerified` — [2]에서 저장한 "비밀번호 재설정
  전용 인증완료" 플래그를 원자적으로 조회+삭제(1회만 소비 가능, `checkAndDeleteEmailVerified`와
  동일한 Lua 스크립트를 다른 키에 재사용)
- `MemberService.resetPassword` — 대상 검증 후 사용자가 입력한 새 비밀번호를 그 자리에서 해시·저장하고 모든 기기 세션을 끊는 트랜잭션
- `redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified` — 코드 비교·실패 횟수 증가·5회 도달 시 관련 키 삭제를 Lua 하나로 처리하고 결과(0/실패 횟수/-1)만 돌려줌
- `MailService.checkAuthCodeForPasswordReset` — 위 결과를 400/423 응답으로 바꾸고 -1이면 계정을 동결
- `MemberAdvanceRepository.freezeMemberByEmail` — 로그인 5회 실패 동결과 공용(상태가 COMPLETE일 때만 FREEZE 전이)

---

## 9. 회원 상태(MemberStatus)별 로그인 가능 여부

자세한 전이 규칙은 [`MEMBER_STATUS_FSM.md`](./MEMBER_STATUS_FSM.md) 참고. 로그인 관점에서의 요약:

| 상태 | 로컬 로그인(§2) | OAuth2(§3/§4) | JWT 인증(§5) |
|---|---|---|---|
| PENDING | 차단 ("아직 처리 대기중") | (신규 가입만 발생, PENDING 자체 로그인 케이스 없음) | 403 |
| COMPLETE | 허용 | 허용 | 허용 |
| FROZEN | 차단 + 인증메일 발송 | 차단 + 인증메일 발송 | 403 |
| BANNED | 차단 ("정지된 회원입니다", **403**) | ⚠ 명시적 분기 없음 — 로그인 자체는 성공, 토큰 발급됨 | 403 |
| DELETED | isDeleted() 체크에서 이미 "존재하지 않는 회원"으로 처리 | 동일 | "없는 회원입니다"(400) |

`checkAuth`(PortOne 본인인증, §10)는 로그인 자체와는 별개로 로그인 후(JWT 인증된 상태에서) 호출하는
API라 위 표에는 포함하지 않는다.

> ⚠ **BANNED 처리 공백(OAuth2만 남음)**: `CustomUserDetailService.loadUserByUsername`(§2)은 `BANNED`를
> `NonMemberException(MEMBER_BANNED)`로 명시적으로 분기하지만, `CustomOAuth2Service`(§3/§4)의
> `whenExistMember`는 아직 상태를 확인하지 않고 그대로 `CustomOAuth2User`를 반환한다 — `BANNED`
> 계정도 OAuth2 로그인 자체(및 JWT 발급)는 성공한다. 다만 발급된 토큰으로 그 이후 아무 API나 호출하는
> 순간 §5의 `JwtAuthFilter`가 `status != COMPLETE`로 403 처리하므로, 실질적으로 서비스 이용은 결국
> 차단된다 — 사용자에게 노출되는 실패 시점·메시지가 의도와 다를 뿐이다.
> 별도 요청이 있을 때 `BANNED` 분기를 §3/§4에도 명시적으로 추가하는 것을 고려할 수 있다.

---

## 10. `checkAuth`(PortOne 본인인증)와의 경계

```
POST /api/v1/member/auth/check  →  MemberService.checkAuth(request)   [트랜잭션 없음]
        │
        ├─ purpose == EMAIL_FIND (로그인 불필요)
        │     └─ IdentityVerificationService.findEmailByIdentity(identityVerificationId)   [트랜잭션 없음]
        │           RedisUserInfoService.getAndDeleteEmailFindVerification(id)
        │             └─ false → RuntimeException("인증 정보가 없거나 만료되었습니다.")
        │           authClient.getForObject(PortOne identity-verifications/{id})
        │             └─ null / status != VERIFIED → RuntimeException("인증되지않았습니다")
        │           CiHashUtil.hash(ci) → MemberAdvanceRepository.findByCiHash(ciHash)
        │             └─ 없음 → NonMemberException
        │           return AuthCheckResponse(email)
        │
        ▼
MemberService.securityMemberRead()   ← DB 재조회 없이 SecurityContext 회원 그대로 사용
  └─ null → RuntimeException("로그인이 필요합니다.")
        │
        ▼
IdentityVerificationService.verifyIdentity(member, identityVerificationId)   [트랜잭션 없음]
        │
        ▼
RedisUserInfoService.getAndDeleteIdentityVerification(memberId)
  └─ 없음/불일치 → RuntimeException("인증 정보가 없거나 일치하지 않습니다.")
        │
        ▼
authClient.getForObject(PortOne identity-verifications/{id})
  ├─ null / status != VERIFIED → RuntimeException("인증되지않았습니다")
  └─ verifiedCustomer == null → 아무 것도 반영하지 않고 반환
        │
        ▼
MemberAdvanceRepository.checkDuplicateCi(ciHash, memberId)   (ci 있을 때만)
  └─ 중복 → RuntimeException("이미 본인인증이 완료된 계정이 존재합니다.")
        │
        ▼
nameChanged / 전화번호만 변경 판단 (전화번호만 변경 시 BusinessAuthRepository.findByMemberIdAndDeletedFalse)
        │
        ▼
member.updateVerificationInfo(...) / member.resetBusinessAuthCompleted()   ← detached 객체에 메모리상으로만 적용
        │
        ▼
┌─ IdentityVerificationService.applyVerifiedIdentity(member, businessAuthReset, partnerContactSyncRequired) ─┐
│   [@Transactional]                                                                                         │
│   MemberAdvanceRepository.updateVerificationInfo(member)        ← 벌크 UPDATE                              │
│   MemberAdvanceRepository.resetBusinessAuthCompleted(memberId)   (businessAuthReset일 때만)                │
│   OutboxEventPublisher.publish(PLATFORM_PARTNER_CONTACT_SYNC)    (partnerContactSyncRequired일 때만)       │
│   OutboxEventPublisher.publish(MEMBER_UPDATE)                                                              │
└────────────────────────────────────────────────────────────────────────────────────────────────────────────┘
        │
        ▼
return AuthCheckResponse.empty()
```

**관련 컴포넌트**
- `MemberService.checkAuth` — purpose 분기와 SecurityContext 회원 전달만 하는 진입점
- `IdentityVerificationService` — PortOne 본인인증 조회·검증을 트랜잭션 밖에서 처리하고 DB 반영만 짧은 트랜잭션으로 묶는 서비스
- `MemberRepository.updateVerificationInfo` / `resetBusinessAuthCompleted` — 회원 재조회 없는 벌크 UPDATE 쿼리
- `Member.updateVerificationInfo` — 검증된 실명·생년월일·성별·전화번호·ciHash 반영 + `authCheck=true`(JwtAuthFilter 본인인증 게이트 조건)
- `CiHashUtil` — CI 원문 대신 저장·조회에 쓰는 해시 생성

---

## 11. Redis 키 정리 (`RedisUserInfoService`)

| 키 접두사 | 용도 | TTL |
|---|---|---|
| `member-info-key-{id}` | 로그인 세션의 회원 정보 캐시(JSON) — 기기와 무관하게 회원당 하나, 모든 세션이 공유 | 1일(access JWT 수명과 동일, 로그인 시) / 기존 TTL 유지(갱신 시) |
| `member-refresh-sessions-{id}` | 회원별 refresh 세션 FIFO 리스트(Redis List, 각 원소가 `SessionEntry`(refreshToken+fcmToken+platform) JSON — task.md 5번/multilogin, fcm 토큰 연동은 [`FCM_TOKEN_SESSION_DEV.md`](./FCM_TOKEN_SESSION_DEV.md) 참고) | 30일(로그인마다 EXPIRE로 갱신) |
| `fcm-token-owner-{token}` | FCM 토큰 → 현재 소유 memberId 역인덱스([`FCM_TOKEN_SESSION_DEV.md`](./FCM_TOKEN_SESSION_DEV.md) §2) | 30일(등록/이전 시마다 갱신) |
| `member-authcode-key-{email}` | 이메일 인증코드 | 5분(동결 계정 코드는 10분) |
| `member-authcode-fail-{email}` | 현재 인증코드 입력 실패 횟수(가입·동결 해제) | 코드 남은 시간과 같음, 5회째 코드와 함께 삭제 |
| `member-frozen-authmail-count-{email}` | 동결 계정 인증메일 발송 횟수 | 1시간(최초 발송 시 세팅) |
| `member-password-change-fail-{memberId}` | 로그인 상태 비밀번호 변경의 현재 비밀번호 실패 횟수 | 1시간(최초 실패 시 세팅, 5회 도달 시 삭제) |
| `member-verified-email-{email}` | 이메일 인증 완료 플래그 | 10분 |
| `member-login-fail-{email}` | 로그인 실패 횟수 | 1시간 (최초 실패 시 세팅, 5회 도달 시 삭제) |
| `member-identity-verify-{memberId}` | 본인인증(checkAuth) 진행 중 uuid | 10분 |

> **기기(멀티로그인) 구분**: 예전에는 `member-refresh-key-{memberId}-{deviceType}`처럼 OS 단위로
> 키를 나눴다 — `{memberId}` 하나뿐이던 시절(세션 1개)보다는 나아졌지만, 여전히 같은 OS에서 다시
> 로그인하면(예: 안드로이드 폰 두 대) 뒤에 로그인한 기기가 앞 기기를 강제로 밀어냈다. 지금은 기기
> 하나하나를 **refresh 토큰 원문 자체**로 구분하고, `member-refresh-sessions-{memberId}` Redis List
> 하나에 회원의 모든 세션을 모아둔다 — OS 값은 더 이상 세션 키에 들어가지 않는다.
> - **로그인**(`setLoginUserInfo`): `RPUSH`로 새 refresh 토큰을 리스트 맨 뒤에 쌓고, `LTRIM key
>   -MAX_LOGIN_SESSIONS -1`로 최근 `RedisUserInfoService.MAX_LOGIN_SESSIONS`(3)개만 남긴다.
>   4번째 로그인이 들어오면 가장 오래된(맨 앞) 세션이 자동으로 잘려나가는 게 `LTRIM`의 기본 동작이라,
>   FIFO 축출을 위한 별도 로직 없이 리스트 연산 두 줄로 끝난다(multilogin 1·2번). 단, 이 `LTRIM`을
>   실행하기 **전에** `purgeExpiredSessions(memberId)`(아래 문단)로 이미 만료된 세션부터 지운다.
> - **재발급 검증**(`isActiveSession`, §5-3): `purgeExpiredSessions(memberId)`가 반환한(=그 시점에
>   살아있는) 세션 목록에 `List.contains`로 그 토큰이 남아있는지만 본다 — 세션이 최대 3개뿐이라 스캔
>   비용은 무시할 만하다.
> - **로그아웃**(`logOutSession`, §6): 요청이 보낸 refresh 토큰 하나만 `LREM key 0 refreshToken`으로
>   제거한다 — 다른 세션은 그대로 남는다(multilogin 3번).
> - **회원 탈퇴**(`logOutAllDevices`, `RabbitMqManager`의 MEMBER_DELETE 처리 —
>   `docs/OUTBOX_CDC_FLOW_DEV.md` 참고. 관리자 수동 재실행 경로도 이제 옛 `FailedEventService`가
>   아니라 `InboxEventService`를 거친다):
>   `member-info-key-{id}`와 `member-refresh-sessions-{id}`를 한 번에 `DEL`한다 — 리스트 하나만
>   지우면 그 회원의 모든 세션이 한꺼번에 사라지므로, 예전처럼 `DeviceType.values()`를 순회하며
>   키를 여러 개 열거할 필요가 없다.
> - 클라이언트가 자체 생성해 보내던 `X-Device-Id` 헤더/`device_id` 쿠키 방식(과 로그인 중인 기기
>   목록을 추적하던 별도 인덱스 `member-device-set-{id}`)은 여전히 쓰지 않는다 — 기기 식별자가
>   필요 없어졌다. refresh 토큰 자체가 발급마다 유일하므로 그 값이 곧 기기 식별자 역할을 한다.

> **만료된 세션의 자동 정리(`purgeExpiredSessions`/`isDeadSession`, `RedisUserInfoService`)** —
> `setLoginUserInfo`/`isActiveSession` 둘 다 리스트를 다루기 전에 먼저 `purgeExpiredSessions(memberId)`를
> 호출한다 — `LRANGE`로 세션 리스트를 전부 읽고, 원소마다 `isDeadSession(session)`(내부적으로
> `jwtUtility.isExpire(token)`을 호출하되 파싱 자체가 실패하는 값도 방어적으로 만료로 간주)으로
> 이미 시간 만료된 refresh 토큰을 골라 `LREM`으로 지운 뒤, 그 시점에 살아있는 세션 목록만 돌려준다.
> `member-refresh-sessions-{id}` 키의 TTL(30일)은 로그인마다 `EXPIRE`로 다시 세팅된다 — 그런데
> 리스트 안의 개별 refresh 토큰은 저마다 자기가 발급된 시점부터 30일이라, 다른 기기가 나중에
> 로그인해 키 TTL만 갱신되면 먼저 발급된 토큰은 JWT 자체로는 이미 만료됐는데도 리스트 안에는 계속
> 남아있는 상태가 생긴다. 이를 그대로 두면 (1) `MAX_LOGIN_SESSIONS`(3) 한도가 죽은 세션까지
> 세어버려서 실제로 로그인 중인 기기 수보다 적게 새 로그인을 받아주고, (2) 이미 죽은 토큰이 매번
> 스캔·비교 대상으로 남는다. 세션이 최대 3개뿐이라 매 호출마다 전체를 다시 훑어도 비용이
> 무시할 만해서, 별도 배치나 백그라운드 스케줄러 없이 "로그인 시점"과 "재발급/로그아웃 검증 시점"
> 두 군데에 끼워 넣는 방식(lazy cleanup)으로 충분하다고 판단했다 — TODO.md의 fcm_token 이력처럼
> 별도 정리 배치가 필요한 무기한 누적 데이터가 아니라, 애초에 최대 3개로 크기가 고정된 리스트라서다.

> **`setLoginUserInfo`가 Lua 스크립트(`RedisLuaScript`)로 되어 있는 이유**: `member-info-key` SET,
> 세션 리스트 `RPUSH`+`LTRIM`+`EXPIRE`까지 한 번에 갱신한다. 일반 Java 코드로 명령을 하나씩 호출하면
> 그 사이에 다른 요청(동시 로그인)이 끼어들어 `LTRIM`이 잘못된 개수를 기준으로 자를 여지가 생기는데,
> Redis는 Lua 스크립트 하나를 단일 명령처럼 원자적으로 실행하므로 이 문제를 락 없이 해결한다.
> `logOutSession`은 `LREM` 단일 명령이라(그 자체로 이미 원자적) Lua가 필요 없다. `logOutAllDevices`
> (탈퇴)도 지울 키가 정확히 2개(`member-info-key`, `member-refresh-sessions`)로 고정돼 있어 단일
> `DEL` 호출로 충분하다.

---

## 12. 필터 체인 순서 (`SecurityConfig`)

```
1. LoginFilter          (UsernamePasswordAuthenticationFilter 대체 — /member/request/login 처리)
2. UsernamePasswordAuthenticationFilter 위치
3. JwtAuthFilter         (addFilterAfter UsernamePasswordAuthenticationFilter)
4. RateLimitFilter       (addFilterAfter JwtAuthFilter — 인증된 memberId 기준 rate limit 키 사용)
```

OAuth2 리다이렉트 흐름(§3)의 `OAuth2AuthorizationRequestRedirectFilter`/`OAuth2LoginAuthenticationFilter`는
`security.oauth2Login(...)`으로 등록되는 Spring Security 표준 필터로, 별도 `addFilterBefore/After` 없이
기본 위치(`UsernamePasswordAuthenticationFilter` 이전)에 자동 배치된다.

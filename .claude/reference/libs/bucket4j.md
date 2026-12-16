# Bucket4j (Redisson 백엔드) — 요청 수 제한

## 두 가지 입구
- 전역·URL 단위: `RateLimitFilter`(infra, `OncePerRequestFilter`) + `RateLimitPolicy` enum. `isGlobal()` 정책은 모든 사용자가 버킷 하나를 공유, 나머지는 회원 ID(인증 후) 또는 IP 단위.
- 메서드 단위: `@RateLimited(key = "#member.id", prefix = "ratelimit:...:", capacity, refillPeriodSeconds)` → `RateLimitAop`, `AopOrder.RATE_LIMIT`(락·트랜잭션보다 바깥, 가장 싸게 거절).
- 외부 API 호출 속도 제어는 별도: `KopisApiRateLimiter`, `TicketmasterApiRateLimiter`(배치 전용).

## 이렇게 쓴다
- 버킷 상태는 Redis에 있으므로 인스턴스가 늘어도 한도가 공유된다.
- 키는 SpEL로 파라미터를 이름 참조. prefix는 기능별로 겹치지 않게 `ratelimit:<기능>:` 형태.
- 정책 값(용량·리필 주기)은 근거를 주석에 남긴다.
- 새 URL 단위 정책은 `RateLimitPolicy`에, 특정 서비스 메서드 보호는 `@RateLimited`로.

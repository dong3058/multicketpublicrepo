# Spring Data Redis · redis-om (Redis Stack)

## 구조
- 모든 Redis 코드는 `infra`(`redis/service/*`, `config/infra/RedisConfig`). domain은 포트로만 접근한다(예: `MemberAuthStore` ← `RedisUserInfoService`).
- 용도별 서비스: 로그인 세션·회원 캐시(`RedisUserInfoService`), 공지·점검(`NoticeRedisService`), 약관(`ConsentDocumentRedisService`), 계좌 인증(`AccountVerificationRedisService`), 주문 캐시(`TicketOrderCacheService`), 사용자 로그 버퍼(`RedisUserLogBuffer`).
- 자동완성은 redis-om(RediSearch): `AutoCompleteDocument`(`@Document`) + `AutoCompleteRedisRepo`. 메타모델은 `infra/src/main/generated`.

## 이렇게 쓴다
- 여러 키를 함께 바꾸는 갱신은 Lua 스크립트(`RedisLuaScript` + `DefaultRedisScript`)로 원자 처리한다(전 기기 로그아웃, FCM 토큰 부착).
- `Member`는 JSON으로 캐시된다. 엔티티에 getter 형태 파생 메서드를 추가하면 `@JsonIgnore`, 아니면 역직렬화 실패.
- 캐시 무효화는 DB 커밋 뒤에 일어나야 하므로 Outbox 이벤트(`*_CACHE_EVICT`, `MEMBER_UPDATE`)로 발행한다. 트랜잭션 안에서 바로 `delete`하지 않는다.
- 자주 읽는 값은 Caffeine 로컬 캐시를 앞에 둘 수 있다(`caffeine.md`).

## 테스트
- Redis를 mock하지 않는다. 로컬 Redis Stack(6379)에 실제로 붙인다(`AutoCompleteRedisIntegrationTest` 형태).

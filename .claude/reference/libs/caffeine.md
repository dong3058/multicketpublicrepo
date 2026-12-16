# Caffeine — 로컬(L1) 캐시

## 쓰는 곳
- 조회 캐시: `PerformanceDetailCacheService`(공연 상세, 10분·최대 1000개), `MainBannerCacheService`, `SearchKeywordCacheService`, `MaintenanceCacheService`, `PublicHolidayCalendar`.
- Redis 앞단 짧은 캐시: `RedisUserInfoService`(10초).
- 락 객체 보관: `MemberPurchaseLock`(만료 정책 없음).

## 이렇게 쓴다
- `@Cacheable` 대신 서비스 안에서 `Caffeine.newBuilder()`로 직접 만든다. 만료(`expireAfterWrite`)와 크기(`maximumSize`) 값과 이유를 필드 주석에 남긴다.
- 원본 데이터가 바뀌면 Outbox 이벤트(`PERFORMANCE_DETAIL_CACHE_EVICT` 등) 소비 시점에 `invalidate`한다 — 커밋 전에 지우면 옛 값이 다시 채워진다.
- 캐시 서비스는 `domain`에 둘 수 있다(caffeine은 domain 의존성).
- 인스턴스마다 따로 갖는 캐시다. 여러 인스턴스에서 즉시 일치가 필요한 값이면 Redis를 쓴다.

## 하지 않는 것
- 사용 중인 객체(락 등)를 시간·크기 만료가 있는 캐시에 넣지 않는다.

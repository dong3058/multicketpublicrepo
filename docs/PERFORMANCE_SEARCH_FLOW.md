# 공연 검색/목록 조회

> 파일 위치: `docs/PERFORMANCE_SEARCH_FLOW.md`
> 관련 코드: `com.yeogong.demo.performance.*`, `com.yeogong.demo.keyword.*`, `com.yeogong.demo.redis.service.AutoCompleteRedisService`
> 모든 엔드포인트 경로는 `ApiVersionPathConfig`가 전역으로 붙이는 `/api/v1` 접두어 기준이다(v2 전용 컨트롤러와 `ShareController`는 제외, api-versioning 스킬 참고).

## 개요

| 항목 | 값 |
|---|---|
| 국내 목록 엔트리 | `GET /api/v1/performances`, `/recommend`, `/imminent`, `/main-banner`, `/autoComplete/{keyword}` |
| 해외 목록 엔트리 | `GET /api/v1/overseas/performances` (해외 상세 엔드포인트 없음 — 목록 카드가 상세 값을 전부 포함) |
| 조회 단위 | 국내는 `Performance` 행 자체, 해외는 묶음(`OverseaPerformanceGroup`, 같은 공연·같은 공연장 회차를 카드 한 장으로 합침) |
| 캐시 | 상세(`PerformanceDetailCacheService`), 메인배너(`MainBannerCacheService`), 검색어(`SearchKeywordCacheService`) — 전부 인스턴스 로컬 Caffeine(L1), Redis 캐시 아님 |
| 자동완성 검색엔진 | Redis(redis-om, RediSearch) `autoCompleteDataIdx` 하나를 국내/해외가 공유, `performanceType` 필드로만 구분 |
| 인증 | 전부 선택적(비로그인 허용) — `memberService.securityMemberIdOrNull()` |

---

## 1. 국내 공연 목록 조회 (`GET /api/v1/performances`)

```
PerformanceController.getPerformances(pageRequest)
        │
        ▼  [AOP] @LogUserAction(TAG_CLICK, PERFORMANCE) → UserLog 비동기 기록
        ▼
PerformanceService.getPerformances(req, memberId)
        │
        ▼
AdvancePerformanceRepository.getPerformances(req, memberId)   [@Transactional(readOnly=true)]
        │
        ▼  SQL① selectListRows(memberId) — 목록 컬럼만 select
        │     memberId != null → favorite LEFT JOIN도 같은 쿼리에 포함(별도 즐겨찾기 조회 없음)
        │  .where(buildFilter(req, memberId)) .orderBy(listOrder(sort)) .limit(11)
        │
  ┌─────┴──────────────────────────────────────────────┐
  │ buildFilter(req, memberId)                          │
  │  ├─ listCursorCondition(sort)        (표1)          │
  │  ├─ deleted = false                                 │
  │  ├─ CollectedGenrePolicy.notHiddenKopis              │
  │  ├─ blockRepositoryAdvance.notBlockedByMember(memberId) — null이면 조건 생략 │
  │  ├─ isOpenRun 3-way                   (표2)          │
  │  ├─ keyword → title.contains OR venue_name.contains (LIKE, 대소문자 구분) │
  │  ├─ genre   → genre_association EXISTS(blocked=false, genreType=?) — 비수집 장르면 필터 자체 생략 │
  │  ├─ region  → region = ?                             │
  │  ├─ price   → price ≤ ?                               │
  │  └─ startDate/endDate → start_date 비교(둘 다/한쪽만) │
  └──────────────────────────────────────────────────────┘
        │
        ▼
  size>10 → hasNext=true, 앞 10개만 반환
        │
        ▼  SQL② findGenres(pageIds, onlyVisible=true) — genre_association 조인, blocked=false, id순
        ▼
ResponsePerformanceDto { list, hasNext, cursorId/cursorStartDate/cursorPrice, applied* }
```

**표1 — 정렬별 정렬 기준·커서**

| sort | ORDER BY | 커서 조건(cursorId≠0) |
|---|---|---|
| `IMMINENT`(기본) | `start_date asc, id asc` | `start_date>cursorStartDate OR (= AND id>cursorId)` |
| `LATEST` | `id desc` | `id<cursorId` |
| `PRICE_ASC` | `coalesce(price,0) asc, id asc` | `price>cursorPrice OR (= AND id>cursorId)` |

**표2 — `isOpenRun` 분기**

| 요청값 | WHERE 조건 | 비고 |
|:---:|---|---|
| `null` | `end_date IS NULL OR end_date > now` | 오픈런은 보통 `end_date`가 null이라 자연히 포함 |
| `true` | `isOpenRun=true AND (end_date IS NULL OR end_date > now)` | KOPIS 동기화가 과거 `end_date`를 잘못 채운 오픈런을 추가로 제외 |
| `false` | `isOpenRun=false AND end_date > now` | 진행 중 일반 공연만 |

**관련 컴포넌트**
- `AdvancePerformanceRepository.selectListRows` — 로그인 시 즐겨찾기까지 한 쿼리로 LEFT JOIN(비로그인은 목록 컬럼만)
- `AdvancePerformanceRepository.findGenres` — 페이지 공연들의 장르를 SQL 한 번으로 붙임(onlyVisible로 공개/창작자용 겸용)
- `blockRepositoryAdvance.notBlockedByMember` — 로그인 회원이 차단한 공연 제외
- `CollectedGenrePolicy` — KOPIS 비수집 장르만 가진 공연을 목록에서 가림, 비수집 장르로 거는 필터는 무시

---

## 2. 국내 공연 상세 조회

| 엔드포인트 | 차이 |
|---|---|
| `GET /api/v1/performances/{id}?seasonId=` (v1) | 지역 필드 `area`, L1 캐시 적용 |
| `GET /api/v2/performances/{id}` (`PerformanceV2Controller`) | v1과 동일 로직, 지역 필드만 `region`(#138) — 캐시 없음, 항상 라이브 |
| `GET /p/{id}` (`ShareController`, OG 미리보기) | 캐시·즐겨찾기·할인 없이 엔티티만 반환, `@LogUserAction` 대상 아님(크롤러 반복 호출) |

```
PerformanceService.getPerformanceDetail(id, memberId, seasonId)   [@LogUserAction(PERFORMANCE_VIEW)]
        │
        ▼  SQL① performancePort.findVisibleDetailLiveRows(id, memberId)
        │     노출 조건(삭제·비수집 KOPIS 가림) + 회차 LEFT JOIN + (로그인 시) 즐겨찾기 LEFT JOIN, 한 쿼리
        ├─ 결과 없음 → ResourceNotFoundException("없는 공연입니다")   ← 캐시보다 먼저 확인
        ▼
performanceDetailCacheService.get(id)   ← L1(Caffeine) — 공연 정보 + 할인 + 시즌 목록만
        ├─[미스/expireAfterWrite(10분) 경과] 이 스레드가 동기 조회 후 캐시 적재
        ├─[refreshAfterWrite(2분) 경과]      stale 값 즉시 반환 + refreshExecutor로 백그라운드 재조회
        └─[fresh 히트]                       그대로 반환
        │
        ▼
current = PerformanceSeasonService.resolveCurrent(cached.seasons, now)
  current.id ≠ cached.cachedCurrentSeasonId(시즌 경계 넘음)
    → refreshCurrentSeason(id) → invalidate → 캐시 다시 get(id)
selected = PerformanceSeasonService.select(seasons, seasonId, now)   ← null이면 대표 시즌, 남의 시즌이면 404
        │
        ▼
live.ticketDates() 중 selected 시즌 것만 → TicketDateDto.from(row, cached.limitTime)
        │
        ▼
cached.toBuilder()
  .ticketDates(...) .isFavorite(live.favorite()) .seasons(SeasonTabDto.listOf(...))
  [selected != null] → startDate/endDate/ticketOpenDate/price(시즌 최저가)
    selected ≠ 대표 시즌 → discounts = ticketAccountService.getDiscountsBySeasonId(selected.id)
  .isUpcoming(now < ticketOpenDate)
```

**관련 컴포넌트**
- `PerformanceDetailCacheService` — `ticketDates`/`isFavorite`은 절대 캐시에 넣지 않음(잔여 좌석·즐겨찾기는 회원·재고 민감값)
- `AdvancePerformanceRepository.findVisibleDetailLiveRows` — 노출 확인·회차·즐겨찾기를 한 쿼리로(캐시 히트 시 상세 조회의 SQL은 이것 하나)
- `PerformanceSeasonService.select`/`resolveCurrent` — seasonId 검증과 대표 시즌 판정
- `PerformanceUpdateService` — 수정/삭제 시 `OutboxEventPublisher.publish(PERFORMANCE_DETAIL_CACHE_EVICT, ...)`로 캐시 무효화 예약(CDC 경로는 `OUTBOX_CDC_FLOW_DEV.md`)

---

## 3. 자동완성 — 국내/해외 통합 (`GET /api/v1/performances/autoComplete/{keyword}?performanceType=`)

```
URLDecoder.decode(keyword) → PerformanceService.autoComplete(decoded, performanceType)
        │
        ▼
AutoCompleteData.normalizeForSearch(keyword)
  NFC 정규화 → 토크나이저 구분자(,.<>{}[]"':;!@#$%^&*()+=~-) 제거 → 공백 전부 제거
  (저장값 titleNoSpace/venueNoSpace와 동일한 함수 — 저장과 검색이 같은 정규화라야 매칭된다)
  │
  ├─ 결과가 비거나 미완성 한글 자모 포함 → Redis 호출 없이 [] 반환
  ▼
autoCompleteIndex.search(normalizedWord, performanceType)   ← AutoCompleteRedisService
  performanceType == null → findByTitleTextSearchOrVenueTextSearch
  performanceType != null → ...AndPerformanceType(추가로 PERFORMANCE_TYPE.eq 필터)
  → FT.SEARCH autoCompleteDataIdx "@titleNoSpace:*word* | @venueNoSpace:*word*"  (NOSTEM+WITHSUFFIXTRIE, 최대 5건)
  DataAccessException/JedisDataException 메시지에 "Syntax error" 포함 → 빈 리스트로 흡수(그 외는 재throw)
        │
        ▼
List<AutoCompleteResponse> { title, venue, id=refId, performanceType, countryTag(해외만) }
```

| 필드 | 국내 | 해외 |
|---|---|---|
| `refId`(응답 `id`) | `Performance.id` | `OverseaPerformanceGroup.id`(카드 묶음 PK) |
| `countryTag` | 항상 null | `CountryTag`(US/GB/EU/ETC) |
| Redis 문서 키 | `refId_PERFORMANCE` | `refId_OVERSEA` (합성 키 — 두 엔티티의 PK 시퀀스가 독립적이라 겹침 방지) |

**관련 컴포넌트**
- `AutoCompleteData.normalizeForSearch` — 저장·검색 공통 정규화, `titleNoSpace`/`venueNoSpace`만 색인(원문은 색인 안 함)
- `AutoCompleteRedisService.uploadAutoCompleteData` — 기동 완료 시 + 매일 자정, 전체 재적재(`AdvancePerformanceRepository`/`OverseaAdvanceRepository.findAllForAutoComplete`) 후 `syncOverseaCountryKeywords`로 검색어 캐시 무효화
- `AutoCompleteIndexSuffixTrieUpgrader.ensureIndex` — 인덱스 필드/옵션이 기대와 다르면 `FT.DROPINDEX`(문서 유지) 후 재생성, 업로드 시작마다 호출
- `AutoCompleteRedisService.upsert`/`remove` — 국내 공연 등록·수정·삭제 시 실시간 반영(해외는 야간 배치로만 갱신)

---

## 4. 추천 공연 (`GET /api/v1/performances/recommend`)

```
PerformanceService.getMemberRecommendPerformance()
        │
        ▼
memberService.securityMemberRead()
  ├─ null(비로그인) → AdvancePerformanceRepository.getDefaultRecommendPerformance()
  │     WHERE region=SEOUL AND genre=PLAY(EXISTS 서브쿼리) AND start_date BETWEEN now~+7d
  │     ORDER BY start_date ASC LIMIT 3   (즐겨찾기 조회 없음)
  │
  └─ 회원 있음 → AdvancePerformanceRepository.getRecommendPerformance(member)
        genreCondition  = EXISTS(genre_association WHERE genreType IN 회원 선호장르, 비수집 장르 제외) — 없으면 null
        regionCondition = region = 회원.region — 없으면 null
        둘 다 null → [] 반환, 아니면 있는 조건만 AND 결합
        WHERE combined AND notEnded(now) AND deleted=false AND notHiddenKopis
          AND blockRepositoryAdvance.notBlockedByMember(member.id)
        LIMIT 10   (selectListRows로 즐겨찾기까지 같은 쿼리)
```

**관련 컴포넌트**
- `AdvancePerformanceRepository.getRecommendPerformance` — `performance.region`을 `member.region`과 비교(정확히 같은 시/도 단위)
- `AdvancePerformanceRepository.getDefaultRecommendPerformance` — 비로그인 기본값(서울/연극/D-7/3건 고정)

---

## 5. 공연임박 목록 (`GET /api/v1/performances/imminent?cursorId&cursorStartDate`)

```
AdvancePerformanceRepository.getImminentPerformances(cursorId, cursorStartDate, memberId)
        │
        ▼
WHERE start_date BETWEEN now~+7d
  AND notEnded(now) AND deleted=false AND notHiddenKopis
  AND blockRepositoryAdvance.notBlockedByMember(memberId)
  AND imminentCursorCondition(cursorId, cursorStartDate)
    = cursorId==0 or cursorStartDate==null → 없음(첫 페이지)
    = 있음 → start_date>cursorStartDate OR (= AND id>cursorId)
ORDER BY start_date ASC, id ASC  LIMIT 11
        │
        ▼
ImminentPerformanceResponse { list(selectListRows, 즐겨찾기 포함), hasNext,
  cursorId=마지막.id, cursorStartDate=마지막.start_date }
```

**관련 컴포넌트**
- `AdvancePerformanceRepository.imminentCursorCondition` — `(start_date, id)` 복합 키셋 커서, DB 재조회 없이 응답 커서를 그대로 재사용

---

## 6. 메인 배너 공연 목록 (`GET /api/v1/performances/main-banner`) — 인증 불필요

```
MainBannerCacheService.getMainBannerPerformances()
        │
        ▼  L1(Caffeine) 캐시, 키 1개, expireAfterWrite 10분, 무효화 없음(시간 경과로만 갱신)
  캐시 미스 → load()
    result = findMainBannerCandidates(creatorRegistered=true, now, 5)
                WHERE kopisId IS NULL AND ticketOpenDate > now AND notEnded(now)
                ORDER BY ticketOpenDate ASC, id ASC LIMIT 5
    남은 자리(5-size) > 0 → findMainBannerCandidates(creatorRegistered=false, now, 남은수)
                WHERE kopisId IS NOT NULL AND notHiddenKopis AND ticketOpenDate > now AND notEnded(now)
```

**관련 컴포넌트**
- `MainBannerCacheService` — 창작자 등록 공연을 먼저 채우고 부족분만 KOPIS 공연으로 채움(창작자 공연이 항상 앞)

---

## 7. 검색 키워드 목록 (`GET /api/v1/keyword`) — L1(Caffeine) 캐시

```
SearchKeywordCacheService.getAllKeywords()
  캐시 미스 → load()
    SearchKeywordPort.findAllByDeletedFalse()
      → KeywordType.GENRE(대학로 DAEHAKRO 포함)/FREE, 비수집 장르 키워드는 제외
    overseaPerformancePort.findTop3CountriesByCount() + CountryCode.ETC → OVERSEA
  Map<KeywordType, List<String>>
```

```
POST /api/v1/admin/keyword
        │
        ▼
AdminService.updateSearchKeyword(request)   [@Transactional]
  SearchKeyword soft delete/restore/save + publishEvent(SearchKeywordChangedEvent)
        │ 커밋
        ▼  [AFTER_COMMIT]
SearchKeywordCacheService.onSearchKeywordChanged → invalidate()

AutoCompleteRedisService.uploadAutoCompleteData (기동 완료 시 + 매일 자정)
        └─ syncOverseaCountryKeywords() → SearchKeywordCacheService.invalidate()  (해외 OVERSEA 재계산 유도)
```

**관련 컴포넌트**
- `SearchKeywordCacheService` — Redis가 아니라 인스턴스 로컬 캐시(인스턴스별로 최대 30분 어긋날 수 있음)

---

## 8. 해외 공연 목록 검색 (`GET /api/v1/overseas/performances?keyword=`)

```
OverseaAdvanceRepository.getPerformances(req, memberId)
        │
        ▼  SQL① — OverseaPerformanceGroup(카드 묶음) 조회
WHERE dateCursorCondition(cursorId, cursorStartDate)
  = 있으면 startDate<cursor OR (= AND id<cursor)   (항상 최신순이라 '<' 방향)
  AND notEndedCondition() = COALESCE(end_date, start_date) >= 오늘  (둘 다 null인 일정미정도 제외)
  [keyword≠null] name ILIKE %keyword(이스케이프)% OR city ILIKE %keyword%   ← 네이티브 ilike, 대소문자 무시
  [countryTag≠null] country_tag = ?
  [startDate&&endDate] start_date BETWEEN (날짜만)
ORDER BY start_date DESC, id DESC  LIMIT 11
        │
        ▼  SQL② favoriteRepositoryAdvance.findFavoritedRefIds(memberId, OVERSEA, pageIds)
        ▼
OverseaResponseDto { list, hasNext, cursorId/cursorStartDate, applied* }
```

삭제·차단(`Block`) 필터는 해외에 없다 — 해외 공연은 창작자가 삭제할 수 없고 차단 대상도 국내 `Performance`뿐이다.

**`oversea_performance_group` 조회 인덱스**

| 컬럼 | 인덱스 | 쓰이는 곳 |
|---|---|---|
| `name` | `idx_oversea_performance_group_name_trgm`(GIN trgm) | keyword ILIKE |
| `city` | `idx_oversea_performance_group_city_trgm`(GIN trgm) | keyword ILIKE |
| `start_date, id` | `idx_oversea_performance_group_start_date_id`(복합 btree DESC) | 커서 + 정렬 |

`country_tag`/`country`(국가 집계 GROUP BY)는 인덱스 없음 — 값이 4종뿐이라 플래너가 안 타고, 집계는 검색어 캐시(30분)가 빌 때만 도는 드문 쿼리라 이득이 작다.

**관련 컴포넌트**
- `OverseaAdvanceRepository.buildFilter` — keyword를 `Expressions.booleanTemplate("{0} ilike {1}", ...)`로 직접 조립(QueryDSL `.contains()`는 LIKE로 변환돼 대소문자 구분, `.containsIgnoreCase()`는 인덱스를 못 탐 — 이유는 클래스 주석)
- `OverseaAdvanceRepository.escapeLikePattern` — 키워드 안 `%`/`_`/`\`를 리터럴로 이스케이프

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `performance/controller/PerformanceController.java` | 목록/상세(v1)/자동완성/추천/임박/메인배너 |
| `performance/controller/PerformanceV2Controller.java` | 상세 v2(지역 필드 `region`, #138) |
| `share/controller/ShareController.java` | `GET /p/{id}` 공유 카드(캐시·집계 없음) |
| `performance/overseas/controller/OverseaPerformanceController.java` | 해외 목록 |
| `keyword/SearchKeywordController.java` | `GET /keyword` |
| `performance/service/PerformanceService.java` | 목록/상세/자동완성/추천 서비스 로직 |
| `performance/service/PerformanceDetailCacheService.java` | 상세 L1 캐시(공연 정보+할인+시즌만) |
| `performance/service/MainBannerCacheService.java` | 메인 배너 L1 캐시 |
| `performance/service/PerformanceSeasonService.java` | 시즌 선택/대표 시즌 판정 |
| `performance/repository/AdvancePerformanceRepository.java` | 국내 목록/상세/추천/임박/메인배너 QueryDSL 쿼리 |
| `performance/overseas/repository/OverseaAdvanceRepository.java` | 해외 목록 QueryDSL 쿼리(묶음 단위) |
| `performance/overseas/domain/OverseaPerformanceGroup.java` | 해외 카드 묶음 엔티티(조회 전용) |
| `performance/dto/request/PerformancePageRequest.java` | 국내 목록 요청(`sort`/`cursor*`/필터) |
| `performance/overseas/dto/OverseaPageRequest.java` | 해외 목록 요청 |
| `performance/dto/PerformanceSort.java` | `IMMINENT`/`LATEST`/`PRICE_ASC` |
| `performance/dto/Region.java` | 시/도 단위 지역 필터(17종, 대학로는 `genre=DAEHAKRO`) |
| `genre/GenreType.java`, `genre/CollectedGenrePolicy.java` | 장르 enum, 비수집 장르·KOPIS 가림 규칙 |
| `performance/dto/AutoCompleteData.java` | 자동완성 색인 데이터(정규화 함수 포함) |
| `performance/port/AutoCompleteIndex.java` | 자동완성 색인 out port |
| `redis/service/AutoCompleteRedisService.java` (infra) | Redis 어댑터, 전체 재적재·검색 |
| `redis/.../AutoCompleteIndexSuffixTrieUpgrader.java` (infra) | WITHSUFFIXTRIE 인덱스 자가 복구 |
| `keyword/SearchKeywordService.java`, `SearchKeywordCacheService.java` | 검색어 목록 조회/캐시 |
| `admin/service/AdminService.java` (`updateSearchKeyword`) | 관리자 검색어 수정 → 캐시 무효화 이벤트 |
| `favorite/repository/FavoriteRepositoryAdvance.java` | 해외 목록용 즐겨찾기 일괄 조회(`findFavoritedRefIds`) |
| `block/repository/BlockRepositoryAdvance.java` | 국내 목록/추천/임박 차단 공연 제외 |
| `config/web/ApiVersionPathConfig.java` | 전역 `/api/v1` prefix, v2/공유 컨트롤러 제외 규칙 |
| `db/changelog/changes/100-add-oversea-performance-group.sql` | `oversea_performance_group` 테이블·인덱스 생성 |

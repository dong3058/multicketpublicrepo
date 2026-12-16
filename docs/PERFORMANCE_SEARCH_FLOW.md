# 공연 검색 프로세스

---

## 레이어별 흐름 및 쿼리 조건

### 1. 공연 목록 검색 (`GET /api/v1/performances`)

```
클라이언트
  Query Parameters: PerformancePageRequest
  {
    cursorId,         // Long, default 0 (첫 페이지) — 직전 응답의 cursorId
    sort,             // PerformanceSort, default IMMINENT (IMMINENT 시작일 가까운 순 / LATEST 최신 등록순 / PRICE_ASC 최저가순)
    cursorStartDate,  // LocalDateTime? — sort=IMMINENT의 다음 페이지용 (직전 응답의 cursorStartDate)
    cursorPrice,      // Long? — sort=PRICE_ASC의 다음 페이지용 (직전 응답의 cursorPrice)
    keyword,          // String?
    genre,            // GenreType? (PLAY/MUSICAL/CHILDREN_FAMILY/SCHOOL/FESTIVAL — enum 상수명 그대로 바인딩, 한글명 아님)
    region,           // Region? (시/도 단위. 대학로는 지역이 아니라 genre=DAEHAKRO로 조회)
    isOpenRun,        // Boolean?
    price,            // Long? (상한)
    startDate,        // LocalDateTime?
    endDate           // LocalDateTime?
  }
        │
        ▼
PerformanceController.getPerformances(req, memberId)
  @GetMapping("/api/v1/performances")   ← memberId는 인증된 경우에만 채워짐(비로그인 허용 경로)
        │
        ▼  [AOP]
@LogUserAction(TAG_CLICK, PERFORMANCE)
  → UserLog 비동기 기록 (async)
        │
        ▼
PerformanceService.getPerformances(req, memberId)
        │
        ▼
AdvancePerformanceRepository.getPerformances(req, memberId)
        │
        ▼
buildFilter(req, memberId) — QueryDSL BooleanBuilder 조립
  ┌──────────────────────────────────────────────────────┐
  │  [필수] listCursorCondition(req, sort)               │
  │    IMMINENT  → start_date > cursorStartDate          │
  │                OR (= AND id > cursorId)              │
  │    LATEST    → id < cursorId                         │
  │    PRICE_ASC → coalesce(price,0) > cursorPrice       │
  │                OR (= AND id > cursorId)              │
  │    (cursorId == 0 이면 조건 없음 = 첫 페이지)        │
  │                                                      │
  │  blockRepositoryAdvance.notBlockedByMember(memberId)  │
  │    memberId=null(비로그인) → 조건 없음(무시)          │
  │    memberId 있음 → NOT EXISTS(block WHERE ...)        │
  │                                                      │
  │  [isOpenRun 3-way]                                   │
  │    null  → end_date > now  OR  isOpenRun = true      │
  │    true  → isOpenRun = true                          │
  │    false → isOpenRun = false  AND  end_date > now    │
  │                                                      │
  │  [keyword ≠ null]                                    │
  │    title LIKE %keyword%                              │
  │    OR venue_name LIKE %keyword%                      │
  │                                                      │
  │  [genre ≠ null]                                      │
  │    EXISTS (                                          │
  │      SELECT 1 FROM genre_association                 │
  │      WHERE performance_id = p.id                     │
  │        AND genreType = ?                             │
  │    )                                                 │
  │                                                      │
  │  [region ≠ null]     → region = ?  (대학로는 지역이   │
  │                         아니라 genre=DAEHAKRO)       │
  │  [price ≠ null]      → price ≤ ?   (최솟값 티켓)     │
  │                                                      │
  │  [startDate ≠ null && endDate ≠ null]                │
  │    → start_date BETWEEN startDate AND endDate        │
  │  [startDate만]  → start_date >= startDate            │
  │  [endDate만]    → start_date <= endDate              │
  └──────────────────────────────────────────────────────┘
        │
        ▼
  SELECT id, title, venue_name, start_date, end_date, age_limit, poster_url,   ← SQL ①: 목록에 쓰는 컬럼만
         kopis_id, ticket_open_date, price                                    (엔티티·출연진 EAGER 로딩 없음)
  FROM performance WHERE <filter>
  ORDER BY listOrder(sort)   ← IMMINENT: start_date ASC, id ASC / LATEST: id DESC /
                               PRICE_ASC: coalesce(price,0) ASC, id ASC
  LIMIT 11                   ← hasNext 판정용 +1
        │
        ├─ size > 10 → hasNext = true,  앞 10개만 반환
        └─ size ≤ 10 → hasNext = false, 전체 반환
        │
        ▼
findVisibleGenres(pageIds)   ← SQL ②: genre_association JOIN genre, blocked = false, 연결 id 순
        │
        ▼
favoriteRepositoryAdvance.findFavoritedRefIds(memberId, PERFORMANCE, pageIds)   ← 비로그인이면 SQL 없음
        │
        ▼
ResponsePerformanceDto {
  performanceListDtoList: PerformanceListDto[]   ← PerformanceListDto.of(컬럼 값, genres, isFavorite)
  hasNext: boolean,
  cursorId / cursorStartDate / cursorPrice       ← 마지막 항목 기준 다음 요청용 커서 (빈 목록이면 null)
  appliedSort,
  appliedKeyword / appliedGenre / appliedRegion / appliedIsOpenRun / appliedPrice /
  appliedStartDate / appliedEndDate               ← 요청에서 실제로 적용된 필터 값 그대로 echo (null 미전달 시 null)
}
```

**관련 컴포넌트**
- `AdvancePerformanceRepository.getPerformances` — QueryDSL로 커서·필터 조건을 조립해 목록을
  조회하는 저장소, `buildFilter()`가 조건 조립을 전담
- `blockRepositoryAdvance.notBlockedByMember` — 로그인 회원이 차단한 공연을 목록에서 제외
- `favoriteRepositoryAdvance.findFavoritedRefIds` — 페이지에 담긴 공연들의 즐겨찾기 여부를 한 번에 조회
- `findVisibleGenres` — 페이지에 담긴 공연들의 응답 장르(차단되지 않은 연결만)를 한 번에 조회. 비로그인 요청은
  목록·임박 목록 모두 SQL 2번(`PerformanceListQueryCountTest`가 고정)
- `@LogUserAction` — 요청을 비동기로 `UserLog`에 기록하는 AOP 어노테이션

---

### 2. 공연 상세 조회 (`GET /api/v1/performances/{id}?seasonId=`)

```
GET /api/v1/performances/{id}?seasonId={선택}
        │
        ▼  [AOP]
@LogUserAction(PERFORMANCE_VIEW, PERFORMANCE)
        │
        ▼
PerformanceService.getPerformanceDetail(id, memberId, seasonId)
        │
        ▼
performancePort.findVisibleTicketDates(id)   ← SQL 1번: 노출 조건(삭제·비수집 장르 KOPIS 제외) + 회차 LEFT JOIN
        ├─ 결과 없음 → ResourceNotFoundException("없는 공연입니다")  ← 캐시보다 먼저 확인
        └─ 회차 행 목록(회차 없는 공연은 빈 목록)
        │
        ▼
performanceDetailCacheService.get(id)   ← L1(Caffeine, 프로세스 내 인메모리) 캐시 — 공연 정보 + 할인만
        │
        ├─[캐시 미스 or expireAfterWrite(10분) 경과]
        │     이 스레드가 직접 동기 조회(다른 동시 요청은 대기 후 같은 결과 공유):
        │       advancePerformanceRepository.findPerformanceById(id)
        │         → performanceRepository.findById(id)
        │         → 없으면 RuntimeException("없는 공연입니다")
        │       ticketAccountService.getActiveDiscountsByPerformanceId(id)
        │       PerformanceDetail.from(performance, ticketDates=List.of(), discounts, isFavorite=false)
        │       → 캐시에 적재 (refreshAfterWrite/expireAfterWrite 타이머 리셋)
        │
        ├─[refreshAfterWrite(2분) 경과, expireAfterWrite 이전]
        │     caffeine이 캐시된(stale할 수 있는) 값을 즉시 반환
        │     동시에 전용 스레드풀(refreshExecutor)에서 위 DB 조회를 백그라운드로 재실행(비동기, 논블로킹)
        │
        └─[fresh 캐시 히트] → 캐시된 값 그대로 반환
        │
        ▼
seasons  = ticketAccountService.findSeasons(id)
current  = PerformanceSeasonService.resolveCurrent(seasons, now)
  └─ current.id ≠ cached.cachedCurrentSeasonId (시즌 경계를 넘음)
        PerformanceSeasonService.refreshCurrentSeason(id) → 캐시 invalidate → 다시 get(id)
selected = PerformanceSeasonService.select(seasons, seasonId, now)   ← null이면 대표 시즌, 다른 공연 시즌이면 404
        │
        ▼
회차 행 중 selected 시즌 것만 → TicketDateDto.from(row, cached.getLimitTime())   ← 위에서 라이브로 읽은 회차(시즌 id 포함)에 캐시된 예매 마감으로 구매 불가 여부 계산
        │
        ▼
favoriteRepositoryAdvance.isFavorited(memberId, PerformanceType.PERFORMANCE, id)   ← 비로그인이면 SQL 없이 false
        │
        ▼
cached.toBuilder()
  ├─ ticketDates / isFavorite / seasons(SeasonTabDto, 최근 → 지난 시즌)
  ├─ [selected 있음] selectedSeasonId / startDate / endDate / ticketOpenDate / price(시즌 최저가)
  │     └─ selected ≠ 대표 시즌 → discounts = ticketAccountService.getDiscountsBySeasonId(selected.id)
  └─ isUpcoming = now < ticketOpenDate(선택 시즌 값)
```

**관련 컴포넌트**
- `PerformanceDetailCacheService` — 공연 정보+할인만 담는 L1(Caffeine) 캐시(`ticketDates`/
  `isFavorite`은 캐시하지 않음), 정책·제외 이유는 클래스 주석 참고
- `PerformanceService.getPerformanceDetail` — 캐시된 값 위에 `ticketDates`/`isFavorite`과 선택 시즌 값을 매
  요청마다 라이브로 덮어써 응답을 조립
- `PerformanceSeasonService.select` — seasonId 검증(그 공연 시즌인지)과 대표 시즌 선택
- `SeasonTabDto` — 시즌 선택 목록 항목(seasonId·기간·대표 여부)
- `AdvancePerformanceRepository.findVisibleTicketDates` — 노출 여부 확인과 회차 조회를 한 번에 하는 쿼리
  (캐시 히트·비로그인이면 상세 조회의 SQL은 이것 하나)
- `PerformanceUpdateService`(`update`/`deletePerformance`) — 수정·삭제 시
  `OutboxEventPublisher.publish(PERFORMANCE_DETAIL_CACHE_EVICT, ...)`로 캐시 즉시 무효화를 예약
  (커밋 후 CDC → RabbitMQ → `RabbitMqManager.processByType`이 실제 `invalidate()` 호출,
  [`OUTBOX_CDC_FLOW_DEV.md`](OUTBOX_CDC_FLOW_DEV.md) 참고)

---

### 3. 자동완성 (`GET /api/v1/performances/autoComplete/{keyword}?performanceType=`) — 국내/해외 통합

```
GET /api/v1/performances/autoComplete/{keyword}  (URL 인코딩)
  Query Parameters:
    performanceType   // PerformanceType? (PERFORMANCE=국내 | OVERSEA=해외, 생략 시 둘 다 탐색)
        │
        ▼
URLDecoder.decode(keyword, UTF-8)
AutoCompleteData.normalizeForSearch(keyword)   ← 저장값 titleNoSpace/venueNoSpace를 만드는 것과 같은 함수
  NFC 정규화 → RESERVED_SEPARATORS(,.<>{}[]"':;!@#$%^&*()+=~-) 제거 → 공백 전부 제거
  │
  └─ 결과가 비었거나 미완성 자모 포함 → Redis 호출 없이 [] 반환
        │
        ▼  [performanceType 분기]
  null  → autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch(keyword, keyword)
  not null → autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearchAndPerformanceType(keyword, keyword, performanceType)
        │
        ▼
  → FT.SEARCH autoCompleteDataIdx "@titleNoSpace:*keyword* | @venueNoSpace:*keyword*"
    — NoSpace 필드는 NOSTEM + WITHSUFFIXTRIE, 문서마다 단일 토큰이라 필드마다 INFIX 한 번
      (= 정규화된 원문 전체에 대한 부분일치, 대소문자 무시)
    — 국내 Performance와 해외 OverseaPerformance가 같은 인덱스에 함께 저장됨
  → AutoCompleteData(id, title, venue, performanceType, refId, countryTag)[] (최대 5개)
    — title/venue는 색인하지 않는 응답용 원문
    — id(@Id, Redis 문서 키)는 "refId_performanceType" 합성 키다. 국내 Performance.id와 해외
      OverseaPerformance.id는 서로 독립된 시퀀스라 같은 숫자값이 흔히 겹치는데, 원본 id를 그대로
      키로 쓰면 국내/해외 데이터가 서로 덮어써지는 문제가 있어 performanceType을 키에 합성했다.
      실제 엔티티 PK는 refId에 별도로 담아 응답의 id로 내려준다. countryTag는 해외만 값이 있고
      국내는 항상 null.
        │
        ▼
List<AutoCompleteResponse> { title, venue, id, performanceType, countryTag }
  performanceType: PERFORMANCE(국내) | OVERSEA(해외)
  id: refId 그대로 — 국내면 Performance.id, 해외면 OverseaPerformanceGroup.id(공연 묶음) (둘 다 우리 DB 내부 PK, Long → String)
  countryTag: 국가 태그(해외만; 국내는 null)
```

> 국내/해외 자동완성은 API 엔드포인트만 둘로 나뉘어 있었을 뿐, 실제로는 처음부터 같은 Redis 인덱스
> (`autoCompleteDataIdx`)를 공유해서 두 엔드포인트가 사실상 동일한 결과를 반환하고 있었다(중복이자
> 혼선). 또한 해외 공연 상세/자동완성 응답의 `id`가 `ticketmasterId` 문자열이었는데,
> `POST /api/v1/favorites/{performanceType}/{refId}`(즐겨찾기 추가)의 `refId`는 항상 `OverseaPerformance`의
> 내부 `Long` PK를 요구한다 — 클라이언트가 해외 공연 상세/자동완성 응답의 `id`를 그대로 즐겨찾기에
> 넘기면 실패하는 버그였다.
>
> 별도 테이블이나 새 API를 만드는 대신, 이미 공유 중이던 Redis 인덱스에 `performanceType`
> 필드(`@Indexed`)만 얹어 국내/해외를 구분하도록 했다. 응답 구조를 최소로 바꾸면서 프런트가
> `performanceType`으로 라우팅(국내 상세 vs 해외 상세)만 분기하면 되게 했다. `id` 필드는 국내/해외
> 모두 "우리 DB 내부 PK"라는 의미로 통일했고, 해외 공연의 Ticketmaster 원본 ID가 그 자체로 필요한
> 경우(원본 API 재조회 등)를 위해 `ticketmasterId`는 `OverseaPerformanceListDto`/
> `OverseaPerformanceDetailDto`에 별도 필드로 남겨뒀다.
>
> **관련 컴포넌트**
> - `AutoCompleteData` — Redis document. 자동완성 인덱스 한 건을 표현
> - `AutoCompleteResponse` — 자동완성 API 응답 DTO
> - `OverseaPerformanceDetailDto` — 해외 공연 상세 응답 DTO
> - `PerformanceService` / `OverseaPerformanceService` — 국내/해외 자동완성·상세 조회 서비스
> - `AdvancePerformanceRepository` / `OverseaAdvanceRepository` — 자동완성 인덱스용 조회 쿼리를 갖는 저장소
> - `OverseaPerformanceController` — 해외 공연 상세/자동완성 엔드포인트
>
> 파일별 시그니처 변화는 다음과 같다.
> - `AutoCompleteData`: 생성자를 `(String id, String title, String venue)` →
>   `(String id, String title, String venue, PerformanceType performanceType)`으로 바꾸고,
>   `@Indexed private PerformanceType performanceType` 필드를 신설했다.
> - `AutoCompleteResponse`: 생성자를 `(String title, String venue, String id)` →
>   `(String title, String venue, String id, PerformanceType performanceType)`으로 바꾸고,
>   `private PerformanceType performanceType` 필드를 신설했다.
> - `OverseaPerformanceDetailDto`: 기존 `private String id`(ticketmasterId를 담던 필드)를
>   `private Long id`로 타입 변경하고, `private String ticketmasterId` 필드를 신규로 추가했다.
>   빌더 생성자 파라미터도 `(String id, ...)` → `(Long id, String ticketmasterId, ...)`로 바뀌었고,
>   `from()`은 `.id(p.getTicketmasterId())` 한 줄이었던 것을
>   `.id(p.getId())` + `.ticketmasterId(p.getTicketmasterId())` 두 줄로 바뀌었다.
> - `OverseaAdvanceRepository.findAllForAutoComplete()`: `AutoCompleteData` 매핑을
>   `new AutoCompleteData(o.getTicketmasterId(), o.getName(), o.getCity())`에서
>   `new AutoCompleteData(String.valueOf(o.getId()), o.getName(), o.getCity(), PerformanceType.OVERSEA)`로
>   바꿔, id 소스를 `ticketmasterId` → `o.getId()`(내부 PK)로 교체했다.
> - `AdvancePerformanceRepository.findAllForAutoComplete()`: 같은 `AutoCompleteData` 생성자에
>   4번째 인자로 `PerformanceType.PERFORMANCE`를 추가했다(국내는 id 소스 변경 없음).
> - `PerformanceService.autoComplete()`: 응답 매핑을
>   `new AutoCompleteResponse(x.getTitle(), x.getVenue(), x.getId())`에서
>   `new AutoCompleteResponse(x.getTitle(), x.getVenue(), x.getId(), x.getPerformanceType())`로 바꿨다.
> - `OverseaPerformanceService`: `autoComplete(String keyword)` 메서드와 그 안에서만 쓰이던
>   `AutoCompleteRedisRepo` 의존성을 삭제했다.
> - `OverseaPerformanceController`: `@GetMapping("/autoComplete/{keyword}") autoComplete(...)` 핸들러를
>   삭제했다(→ `GET /api/v1/overseas/performances/autoComplete/{keyword}` 엔드포인트 자체가 없어짐).
> - `com.yeogong.demo.util.aop.UserLogAop`: `GlobalPerformanceClickMetaData.of(detail.getId(), ...)`가
>   `detail.getId()` 타입 변경(String→Long)에 맞춰 `String.valueOf(detail.getId())`로 바뀌었다
>   (로그에 남기는 값 자체는 ticketmasterId에서 내부 id로 바뀐 것).
>
> **후속 수정 (2026-08-10)** — 위 변경으로 목록/자동완성 응답의 `id`는 내부 PK로 바뀌었는데,
> 상세 조회 엔드포인트(`GET /api/v1/overseas/performances/{ticketmasterId}`)는 여전히 문자열
> `ticketmasterId`를 경로 변수로 받고 있어서 프런트가 목록에서 받은 `id`로 바로 상세를 조회할 수
> 없는 불일치가 남아 있었다. `OverseaPerformanceController.getDetail`/
> `OverseaPerformanceService.getDetail`의 경로·파라미터를 `{ticketmasterId}`(String) →
> `{id}`(Long)로 바꾸고, 조회도 `overseaPerformanceRepository.findByTicketmasterId()` 대신
> `findById()`를 쓰도록 했다. `JwtAuthPathPolicy.isOptionalAuthPath()`의 해외 상세 경로 패턴도
> `[^/]+`(임의 문자열) → `\d+`(숫자, 국내 상세 패턴과 동일)로 좁혔다. `OverseaPerformanceRepository
> .findByTicketmasterId()` 자체는 남겨뒀다(다른 호출부는 없지만 배치 파이프라인에서 Ticketmaster
> 원본 ID로 재조회할 여지가 있어 삭제하지 않음).
>
> **후속 수정 (2026-08-15)** — 국내/해외 자동완성을 하나의 Redis 인덱스에 통합한 뒤로, 국내
> `Performance.id`와 해외 `OverseaPerformance.id`가 서로 독립된 시퀀스라 같은 숫자값이 흔히
> 겹치는데 `AutoCompleteData`의 `@Id`가 원본 id를 그대로 Redis 문서 키로 썼기 때문에 나중에 저장된
> 쪽이 먼저 저장된 쪽을 덮어쓰는 버그가 있었다. `AutoCompleteData`에 `refId`(실제 엔티티 PK) 필드를
> 신설하고 `@Id id`는 `refId + "_" + performanceType` 합성 키로 바꿔 국내/해외 데이터가 서로 다른
> Redis 키를 갖도록 했다 — 생성자 시그니처는 그대로이고 내부에서 합성 키를 계산한다. API 응답의
> `id`는 이제 `x.getRefId()`에서 채운다(동작은 이전과 동일, 값 자체는 안 바뀜).
> `AutoCompleteRedisService.upsert()`/`remove()`는 각각 `performanceType` 파라미터를 새로
> 받는다(내부적으로 Redis 키에 필요하기 때문) — 국내 등록/수정/삭제 호출부
> (`PerformanceRegisterService`, `PerformanceUpdateService`)는 모두 `PerformanceType.PERFORMANCE`를
> 명시적으로 넘기도록 고쳤다.
>
> 또한 자동완성 API에 `performanceType` 쿼리 파라미터(선택)를 추가해 국내/해외 분기 검색을
> 지원한다 — 컨트롤러/서비스는 여전히 단일 엔드포인트·단일 메서드로 유지하면서, 값이 오면
> `AutoCompleteRedisRepoImpl.findByTitleTextSearchOrVenueTextSearchAndPerformanceType()`으로
> EntityStream 쿼리 자체에 `PERFORMANCE_TYPE.eq(...)` 필터를 추가로 걸어 Redis 레벨에서
> 국내/해외를 분리한다. 값이 없으면 기존과 동일하게 통합 검색한다.
>
> **후속 수정 (2026-08-24) — title/venue 검색 가중치**: `AutoCompleteData.title`/`venue`에
> `@Searchable(weight=..., nostem=false)`로 서로 다른 RediSearch 가중치를 부여했다(공연명 일치가
> 장소명 일치보다 관련도 높음) — 왜 이 값인지는 `AutoCompleteData` 필드 주석 참고. 스키마 변경이라
> 배포 시 인덱스 재생성이 한 번 필요하다.
>
> 이와 별개로, `AutoCompleteRedisTokenizationTest`는 RediSearch 기본 TEXT 토크나이저가
> 공백뿐 아니라 `,.<>{}[]"':;!@#$%^&*()-+=~` 같은 구두점도 단어 구분자로 취급해 색인 시점에
> 필드값을 여러 토큰으로 쪼갠다는 점을, title/venue에 한글·영문·숫자 값을 넣어 검증한다:
> - 특수문자로 단어 중간이 끊기면(`"레미-제라블"`) 양쪽(`"레미"`, `"제라블"`)이 각각 독립
>   토큰으로 검색된다.
> - 단어 앞뒤를 특수문자로 감싸도(`"!레미제라블!"`) 구분자만 제거되고 단어 자체(`"레미제라블"`)는
>   그대로 검색된다.
> - `containing()`(부분일치)은 진짜 `LIKE '%...%'`가 아니라 **토큰 단위** 부분일치라서, 특수문자로
>   갈라진 토큰 경계를 가로지르는 문자열(`"미-제"`)로는 검색되지 않는다 — 컨트롤러 문서
>   (`PerformanceController.autoComplete()`의 "전방/후방/중간 모두 가능")가 이 토큰 경계 제약까지는
>   설명하지 않고 있었던 것을 이 테스트로 명문화했다. (2026-10-19부터는 검색이 정규화된 NoSpace 필드로
>   바뀌어 경계를 가로지르는 부분 문자열도 검색되며, 테스트 기대값도 그에 맞게 바뀌었다 — 아래 2026-10-19 수정 참고.)

> **후속 수정 (2026-08-28) — 해외 공연 상세 조회 삭제, 자동완성 응답에 countryTag 추가**
>
> **왜** — 앱이 해외 공연 상세 화면을 두지 않기로 결정하면서(task.md 5-1), 상세
> (`OverseaPerformanceDetailDto`)에만 있던 `url`(티켓마스터 링크)·`venueName`·`startDate`·
> `countryTag`를 먼저 목록(`OverseaPerformanceListDto`)에도 그대로 추가했다 — 상세를 거치지
> 않고 카드에서 바로 티켓마스터로 이동하려면 그 값들이 목록 응답에 있어야 했기 때문이다. 그 결과
> 상세가 내려주던 값을 목록이 전부 갖게 되어, 상세 엔드포인트 자체가 더 이상 호출될 이유가 없어졌다
> — 그래서 이번 커밋에서 `GET /api/v1/overseas/performances/{id}`와
> `OverseaPerformanceService.getDetail`/`OverseaPerformanceDetailDto`를 완전히 삭제했다.
>
> **무엇을/어떻게** — 위 §325 후속 수정에서 문자열 `ticketmasterId` → 숫자 `id`로 바로잡았던 그
> 상세 엔드포인트 자체가 이제 없다. `SecurityConfig.freePath`/
> `JwtAuthPathPolicy.isOptionalAuthPath()`의 해외 상세 경로 허용 규칙(`/api/v1/overseas/performances/*`,
> `\d+` 패턴)도 함께 제거해 목록 경로 하나만 남겼다. 같은 이유(카드에 표시할 값이 쿼리
> 파라미터로는 이미 받고 있는데 응답에는 없던 것)로 `AutoCompleteData`/`AutoCompleteResponse`에도
> `countryTag`(선택 파라미터, 국내는 항상 null)를 추가했다.
>
> **로그(UserLog)** — 상세 조회 클릭을 남기던 `ActionType.GLOBAL_PERFORMANCE_CLICK`과
> `GlobalPerformanceClickMetaData`("global_performance_click")도 함께 삭제했다 — 그 액션을 발생시키던
> 엔드포인트 자체가 없어졌기 때문. 과거에 이미 적재된 `user_log` row가 있다면 이 타입으로 역직렬화를
> 시도할 때만 영향받는다(그 외 조회 경로에는 영향 없음).

> **후속 수정 (2026-10-19) — 해외 공연 자동완성이 사실상 동작하지 않던 버그**
>
> **증상** — 운영에서 해외 공연(예: `Mamma Mia! The Musical!`, 장소 `Teatro at Montecasino`) 자동완성이
> 거의 결과를 못 냈다. 로그엔 `InvalidDataAccessApiUsageException: Syntax error at offset N near ...`가
> 반복적으로 찍혔다(한글 미완성 자모 케이스와 동일한 예외 클래스).
>
> **원인 (실제 Redis에 재현해서 확인)** — `keyword.replaceAll("\\s+", "")`가 언어 구분 없이 검색어의
> 공백을 전부 지우고 있었다:
> 1. **다중 단어 영문명이 깨짐** — RediSearch 기본 TEXT 토크나이저는 영문을 공백 기준으로
>    `mamma`/`mia`/`the`/`musical` 같은 개별 토큰으로 인덱싱한다(`AutoCompleteRedisTokenizationTest`가
>    이미 문서화한 토크나이저 동작). 검색어의 공백을 지우면 `mammamia`처럼 토큰 경계가 사라진
>    문자열이 되어, 인덱스에 존재하는 어떤 토큰과도 매칭되지 않는다. 한 단어짜리 검색(`musical`)은
>    같은 코드로도 정상 동작해서 버그가 쉽게 눈에 안 띄었다.
> 2. **예약 문자가 Syntax error를 유발** — `!`, `(`, `)`, `@`, `:` 등 RediSearch 토크나이저 구분자가
>    검색어에 그대로 남아 있으면 FT.SEARCH 쿼리 문법이 깨진다. `catch (DataAccessException |
>    JedisDataException e)`가 메시지에 "Syntax error"가 있으면 빈 리스트로 삼켜서 500은 안 났지만,
>    사용자 입장에선 "검색이 그냥 안 되는" 것으로 보였다.
>
> 공백 제거 자체는 한글에는 필요하다 — 공식 표기의 띄어쓰기가 저장된 공연명과 사용자 입력 사이에
> 자주 어긋나기 때문(예: 저장된 공연명이 `"라이온킹"`(공백 없음)인데 사용자가 `"라이온 킹"`으로
> 입력하면, 공백을 지우지 않는 한 RediSearch 토큰 매칭에 실패한다 — 실측 확인됨). 반면 영문은 토큰이
> 이미 공백 단위로 나뉘어 있어서 공백을 지우면 오히려 역효과만 난다.
>
> 공백 제거 자체가 틀린 건 아니었다 — 한글은 저장된 공연명과 사용자 입력의 띄어쓰기가 자주 어긋난다
> (저장 `"라이온 킹"` ↔ 검색 `"라이온킹"`, 그 반대도). 문제는 검색어만 정규화하고 저장값(색인)은
> 원문 그대로 토큰 단위로 쪼개 두었다는 것이다 — 양쪽 형태가 달라서 어떤 방향으로든 깨졌다(실측 확인).
>
> **고친 내용** — 저장값과 검색어에 **같은 정규화**를 적용한다:
> - `AutoCompleteData.normalizeForSearch()`: NFC 합성 → RediSearch 예약 구분 문자
>   (`,.<>{}[]"':;!@#$%^&*()+=~-`) 제거 → 공백 전부 제거. 이스케이프가 아니라 제거인 이유는, 이
>   문자들이 색인 시점에도 토큰 구분자로만 쓰여 토큰 내용에 남지 않으므로 이스케이프해도 매칭될 게
>   없기 때문이다(실측 확인).
> - 저장: `AutoCompleteData` 생성자가 `title`/`venue`로 검색 전용 필드 `titleNoSpace`/`venueNoSpace`를
>   이 함수로 만든다. 구분자·공백이 없으니 문서마다 단일 토큰이다(이어 붙인 문자열이라 NOSTEM).
>   `title`/`venue`는 색인하지 않고 응답(표시)용 원문으로만 저장한다.
> - 검색: `PerformanceService.autoComplete()`가 검색어를 같은 함수로 정규화하고(비면 Redis 호출 안 함),
>   `AutoCompleteRedisRepoImpl`은 `TITLE_NO_SPACE`/`VENUE_NO_SPACE`로만 `containing()` 한다.
>   결과적으로 정규화된 원문 전체에 대한 부분일치(대소문자 무시)가 되어 한글/영문 분기가 필요 없다 —
>   `"라이온킹"`↔`"라이온 킹"` 양방향, `"mamma mia"`, `"mammamia"`, `"mamma mia! the musical!"` 모두
>   매칭된다. 대신 떨어진 단어 조합(`"mamma musical"`)이나 순서를 바꾼 검색어는 매칭되지 않는다(테스트로
>   고정).
> - 기존 `catch (... "Syntax error" ...)` 처리는 예상 못한 조합에 대한 방어망으로 남겼다.
>
> `OverseaAutoCompleteFixVerificationTest`, `AutoCompleteRedisTokenizationTest`(구분자를 가로지르는
> 부분 문자열이 이제 검색되는 것으로 기대값 변경)로 실제 로컬 Redis에서 확인했다.
>
> **WITHSUFFIXTRIE 수동 적용** — redis-om-spring 1.0.7의 `@Searchable`에는 `withSuffixTrie` 옵션이
> 없어서 `@Document`가 자동 생성하는 `autoCompleteDataIdx`엔 WITHSUFFIXTRIE가 안 걸린다. 그래서
> `AutoCompleteIndexSuffixTrieUpgrader.ensureIndex()`를 `uploadAutoCompleteData()` 시작마다(기동 완료
> 시 + 매일 자정) 호출해 인덱스를 확인한다 — 없으면 만들고, 필드 목록이나 필드 옵션(타입/NOSTEM/
> WITHSUFFIXTRIE)이 `EXPECTED_FIELDS`와 다르면 `FT.DROPINDEX`(DD 없음 — 문서 유지) 후
> `buildSchema()`대로 다시 만들고, 같으면 아무것도 안 한다. 그래서 앞으로 검색 필드를 바꿀 때도
> `AutoCompleteData`/`buildSchema()`/`EXPECTED_FIELDS`만 같이 고치면 배포 후 첫 실행에서 자동 교체된다
> (가중치만 바꾸는 건 감지하지 않음). 자정에도 확인하므로 앱이 떠 있는 동안 redis 컨테이너만
> 재생성돼 인덱스가 사라져도 다음 자정에 스스로 복구된다(`AutoCompleteIndexSelfHealTest`). redis-om이
> 기동 시 보내는 기본 `FT.CREATE`는 인덱스가 이미 있으면 `Index already exists`로 거부되므로 중복
> 생성되지 않는다(MONITOR로 확인). 결과는 같고 속도만 다르다 — 유니크 단어 10만 개 기준 `*miathe*`
> 검색이 WITHSUFFIXTRIE 없이 11~16ms, 있을 때 0ms(FT.PROFILE). 검색 필드가 NoSpace 두 개뿐이고
> 검색어도 단일 토큰이라, 모든 자동완성 쿼리가 필드마다 INFIX 한 번으로 서픽스 트라이를 탄다(FT.EXPLAIN).
>
> **docker-compose의 `Idx` 인덱스 제거** — `uploadAutoCompleteData()`가 예전엔 `@PostConstruct`였는데,
> 이 시점엔 redis-om-spring 1.0.7이 keyspace→엔티티 매핑을 아직 등록하지 않아 레포지토리
> `findAll()`/`deleteAll()`이 인덱스 이름을 못 찾고 라이브러리 기본값인 문자열 `"Idx"`로 `FT.SEARCH`
> 했다(`RediSearchIndexer.getIndexName(Class)`가 클래스가 null이면 `"Idx"` 반환 — 바이트코드로 확인).
> docker-compose redis 시작 스크립트가 `Idx`를 따로 만들던 건 이 증상을 우회하기 위해서였다.
> `uploadAutoCompleteData()`를 `ApplicationReadyEvent`(redis-om 준비 완료 후)로 옮겨 기동 시에도
> `autoCompleteDataIdx`를 쓰게 했고, docker-compose의 `Idx` 생성은 지웠다(`Idx` 없이 관련 테스트 30개
> 통과, MONITOR상 `Idx` 대상 명령 0건). 이로 인해 기동 시 데이터 적재가 컨텍스트 초기화 중이 아니라
> 기동 완료 직후로 늦어진다.
>
> 같은 조사 과정에서 해외 공연 **목록 조회**(`GET /api/v1/overseas/performances?keyword=`)의 대소문자
> 구분 버그도 함께 발견해 고쳤다 — 아래 §7 참고.

> **목록 응답의 적용된 필터 값 echo**: `ResponsePerformanceDto`(§1)와 `OverseaResponseDto`는
> 요청 필터 각각에 대응하는 `appliedXxx` 필드(`appliedKeyword`/`appliedGenre`/`appliedRegion`/
> `appliedIsOpenRun`/`appliedPrice`/`appliedStartDate`/`appliedEndDate`, 해외는
> `appliedCountryTag` 포함)를 그대로 되돌려준다 — 왜 이 필드가 필요한지는 `ResponsePerformanceDto`의
> "task.md 1번" 클래스 주석 참고.

---

### 4. 추천 공연 (`GET /api/v1/performances/recommend`) — 인증 선택적(task.md 2번)

```
GET /api/v1/performances/recommend  [인증 선택적]
        │
        ▼
PerformanceService.getMemberRecommendPerformance()
        │
        ▼
memberService.securityMemberRead()
  │
  ├─ null(비로그인) → AdvancePerformanceRepository.getDefaultRecommendPerformance()
  │                     WHERE region = SEOUL AND genre = PLAY
  │                       AND start_date BETWEEN now AND now+7days
  │                     ORDER BY start_date ASC
  │                     LIMIT 3
  │
  └─ 회원 있음 → AdvancePerformanceRepository.getRecommendPerformance(member)
                  member.genreAssociations → genreTypes 추출, member.region
                  genreCondition   = EXISTS(genre_association WHERE genreType IN (?...))  // null 가능
                  regionCondition  = region = ?                                           // null 가능
                  둘 다 null → [] 반환
                  combined = genreCondition OR regionCondition
                  WHERE (combined)
                    AND (end_date > now OR isOpenRun = true)
                    AND notBlockedByMember(member.id)
                  LIMIT 10
```

**관련 컴포넌트**
- `PerformanceService.getMemberRecommendPerformance` — 로그인 여부로 두 조회 중 하나로 분기
- `AdvancePerformanceRepository.getDefaultRecommendPerformance` — 비로그인 기본 추천(서울/연극,
  공연 시작일 D-7 이내, 시작일 오름차순 3건 고정), 회원 차단 목록은 회원이 없어 적용하지 않음
- `AdvancePerformanceRepository.getRecommendPerformance` — `performance.region`을 `member.region`과
  비교(정확히 같은 시/도가 아니어도 같은 권역이면 추천 대상에 포함, 이유는 코드 주석 참고)
- `blockRepositoryAdvance.notBlockedByMember` — 회원이 직접 차단한 공연을 추천 대상에서 제외(로그인
  회원 추천에만 적용)

---

### 5. 공연임박 목록 (`GET /api/v1/performances/imminent`) — 인증 선택적(task.md 7·8번)

```
GET /api/v1/performances/imminent?cursorId&cursorStartDate  [인증 선택적 — 토큰이 있으면 memberId 식별]
        │
        ▼
PerformanceService.getImminentPerformances(cursorId, cursorStartDate, memberId)
        │
        ▼
AdvancePerformanceRepository.getImminentPerformances(cursorId, cursorStartDate, memberId)
        │
        ▼
imminentCursorCondition(cursorId, cursorStartDate)
  ├─ cursorId == 0 또는 cursorStartDate == null → 조건 없음(초회 요청)
  └─ 둘 다 있음 → start_date > cursorStartDate OR (start_date = cursorStartDate AND id > cursorId)
        │                                          (DB 재조회 없이 요청값을 그대로 씀)
        ▼
WHERE start_date BETWEEN now AND now+7days
  AND 종료 안 됨(end_date null 또는 오늘 자정 이후) AND deleted = false
  AND BlockRepositoryAdvance.notBlockedByMember(memberId)   (비로그인이면 조건 없음)
  AND imminentCursorCondition
ORDER BY start_date ASC, id ASC
LIMIT 11  (10건 + hasNext 판별용 1건)
        │
        ▼
favoriteRepositoryAdvance.findFavoritedRefIds(memberId, PERFORMANCE, pageIds)   ← 비로그인이면 전부 false
        │
        ▼
ImminentPerformanceResponse { list(isFavorite 포함), hasNext, cursorId=마지막 항목.id, cursorStartDate=마지막 항목.start_date }
```

다음 페이지 요청은 이 응답의 `cursorId`/`cursorStartDate`를 그대로 다시 보내면 된다.

**관련 컴포넌트**
- `PerformanceService.getImminentPerformances` — cursorId/cursorStartDate/memberId를 repository에 그대로 위임
- `AdvancePerformanceRepository.getImminentPerformances` — D-7 윈도우 + start_date 기준 키셋
  페이지네이션 조회, 응답에 다음 커서(마지막 항목의 id/start_date)를 함께 담아 반환
- `AdvancePerformanceRepository.imminentCursorCondition` — start_date/id 복합 커서 조건 계산
- `ImminentPerformanceResponse` — 목록 + hasNext + 다음 요청용 cursorId/cursorStartDate

---

### 6. 검색 키워드 목록 (`GET /keyword`) — L1(Caffeine) 캐시

```
GET /keyword
        │
        ▼
SearchKeywordService.getAllKeywords()
        │
        ▼
SearchKeywordCacheService.getAllKeywords()   ← 인스턴스 로컬 Caffeine, 엔트리 1개, expireAfterWrite 30분
  └─ 캐시 미스 → load()
       ├─ SearchKeywordRepository.findAllByDeletedFalse()   → GENRE(대학로 포함) / FREE
       │     └─ GENRE 중 비수집 장르(CollectedGenrePolicy.NON_COLLECTED)는 제외
       └─ OverseaAdvanceRepository.findTop3CountriesByCount() + CountryCode.ETC → OVERSEA
        │
        ▼
Map<KeywordType, List<String>>
```

```
POST /admin/keyword   (관리자 검색어 수정)
        │
        ▼
┌─ AdminService.updateSearchKeyword(request)  [@Transactional] ─────────────┐
│   SearchKeyword soft delete / restore / save                              │
│   ApplicationEventPublisher.publishEvent(SearchKeywordChangedEvent)       │
└───────────────────────────────────────────────────────────────────────────┘
        │  커밋
        ▼  [AFTER_COMMIT]
SearchKeywordCacheService.onSearchKeywordChanged() → invalidate()

AutoCompleteRedisService.uploadAutoCompleteData()  (기동 완료 시 + 매일 자정, 인스턴스마다)
        │
        ▼
SearchKeywordCacheService.invalidate()   ← 해외 공연 데이터 갱신 후 OVERSEA 재계산 유도
```

**관련 컴포넌트**
- `SearchKeywordCacheService` — 공개 검색어 목록을 담는 L1 캐시(로드·무효화·커밋 후 무효화 리스너)
- `SearchKeywordChangedEvent` — 관리자 검색어 수정을 알리는 메모리 내 애플리케이션 이벤트
- `OverseaAdvanceRepository.findTop3CountriesByCount` — 해외 공연 수 기준 상위 3개국 조회

---

### 7. 해외 공연 목록 검색 (`GET /api/v1/overseas/performances?keyword=`)

```
GET /api/v1/overseas/performances?cursorId&cursorStartDate&keyword&countryTag&startDate&endDate   [인증 선택적]
        │
        ▼
OverseaAdvanceRepository.getPerformances(req, memberId)
        │
        ▼
buildFilter(req)
  [cursorId ≠ 0 && cursorStartDate ≠ null]
    start_date < cursorStartDate OR (start_date = cursorStartDate AND id < cursorId)
  notEndedCondition()   ← COALESCE(end_date, start_date) >= 오늘 (끝난 공연 제외, 날짜 둘 다 없는 일정 미정도 제외)
  [keyword ≠ null]
    name ILIKE %keyword(이스케이프됨)%   (네이티브 ILIKE — 대소문자 구분 없음)
    OR city ILIKE %keyword(이스케이프됨)%
  [countryTag ≠ null]  country_tag = ?
  [startDate && endDate]  start_date BETWEEN (날짜 부분만, 둘 중 하나만 보내면 400)
        │
        ▼
  name  → idx_oversea_performance_name_trgm (GIN trgm) 활용
  city  → idx_oversea_performance_city_trgm (GIN trgm) 활용 (091에서 추가)
        │
        ▼
ORDER BY start_date DESC, id DESC LIMIT 11   ← start_date는 공연 시작일(예매 시작일 아님)
        │
        ├─ size > 10 → hasNext = true, 앞 10개만
        └─ size ≤ 10 → hasNext = false
        │
        ▼
favoriteRepositoryAdvance.findFavoritedRefIds(memberId, OVERSEA, pageIds)
        │
        ▼
OverseaResponseDto { performances, hasNext,
  cursorId / cursorStartDate   ← 마지막 항목의 id / 공연 시작일 (빈 목록이면 null),
  appliedKeyword / appliedCountryTag / appliedStartDate / appliedEndDate }
```

삭제(`deleted`)·차단(`Block`) 필터는 해외에 없다 — 해외 공연은 창작자가 삭제할 수 없고, 차단 대상(`Block`)은 국내 `Performance`뿐이다.

**`oversea_performance` 목록 조회에 쓰이는 인덱스**

| 컬럼 | 인덱스 | 쓰이는 곳 |
|---|---|---|
| `name` | `idx_oversea_performance_name_trgm` (GIN trgm, 002) | keyword ILIKE |
| `city` | `idx_oversea_performance_city_trgm` (GIN trgm, 091) | keyword ILIKE |
| `start_date, id` | `idx_oversea_performance_start_date_id` (복합 btree DESC, 091) | `dateCursorCondition` 커서 + `ORDER BY start_date DESC, id DESC` |

`country_tag`(국가 필터)와 `country`(`findTop3CountriesByCount()` GROUP BY)에는 인덱스를 걸지 않는다 —
`country_tag`는 값이 4종뿐이고 정렬+LIMIT 때문에 플래너가 `start_date` 인덱스를 타서 쓰이지 않았고
(EXPLAIN 확인), `country` 집계는 검색어 L1 캐시(30분)가 비었을 때만 도는 드문 쿼리라 배치 쓰기 비용
대비 이득이 작다.

**관련 컴포넌트**
- `OverseaAdvanceRepository.buildFilter` — keyword 필터를 네이티브 ILIKE로 조립
- `OverseaAdvanceRepository.notEndedCondition` — 종료일(없으면 시작일)이 오늘 이전인 공연 제외
- `OverseaAdvanceRepository.escapeLikePattern` — 키워드 안의 `%`/`_`/`\`를 리터럴로 이스케이프

> **후속 수정 (2026-10-19) — 대소문자 구분으로 해외 공연 목록 검색이 거의 안 되던 버그**
>
> **증상** — 운영에서 해외 공연명/도시명으로 검색하면 Ticketmaster 원본 표기(예:
> `Mamma Mia! The Musical!`)와 대소문자가 정확히 일치하지 않는 한 결과가 0건이었다.
>
> **원인 (Postgres로 재현해서 확인)** — QueryDSL `.contains()`가 Postgres `LIKE`(`~~`, 대소문자
> 구분)로 변환됐다. `idx_oversea_performance_name_trgm`(GIN trgm) 인덱스 자체는 대소문자 중립이라
> 죄가 없다 — `LIKE`와 `ILIKE` 둘 다 같은 인덱스로 Bitmap Index Scan이 되는 것을 EXPLAIN으로
> 확인했다. 다만 QueryDSL `.containsIgnoreCase()`로 바꾸면 JPQL이 `lower(컬럼) like lower(패턴)`을
> 생성하는데, 이 형태는 같은 인덱스를 못 타고 Seq Scan으로 떨어진다(20만 건 기준 1.9ms → 45ms,
> EXPLAIN으로 확인). 그래서 `.containsIgnoreCase()`가 아니라 네이티브 `ilike` 연산자를 직접 써야
> 기존 인덱스를 그대로 재사용하면서 대소문자 문제를 없앨 수 있다.
>
> **고친 내용** — `oversea.name.contains(keyword)` 같은 QueryDSL `.contains()` 호출을
> `Expressions.booleanTemplate("{0} ilike {1}", path, pattern)`로 교체했다. `pattern`은
> `escapeLikePattern()`으로 `%`/`_`/`\`를 이스케이프한 뒤 앞뒤에 `%`를 붙인 값이다(이스케이프 없이
> 템플릿 문자열을 직접 쓰면 QueryDSL이 `.contains()`에서 자동으로 해주던 LIKE 메타문자 이스케이프를
> 잃기 때문 — 키워드에 우연히 `%`/`_`가 들어가면 와일드카드로 해석되는 걸 막아야 한다). `city` 컬럼엔
> 원래 trgm 인덱스가 없어서 아래 091 마이그레이션으로 추가했다.
>
> **같이 봐야 할 것** — `AdvancePerformanceRepository`(국내 공연 목록, §1)의 `title`/`venue_name`도
> 동일하게 `.contains()`를 쓰고 있어 같은 대소문자 버그가 있을 가능성이 높다 — 이번 수정 범위에는
> 포함하지 않았다.
>
> **후속 수정 (2026-10-19) — city, start_date+id 인덱스 추가**
>
> ILIKE 전환만으로는 `city` ILIKE와 목록 정렬(`start_date DESC, id DESC` + 커서)이 그대로 Seq Scan이라,
> `091-add-oversea-performance-lookup-indexes.sql`로 두 인덱스를 추가했다(위 표). 20만 건 더미 데이터로
> EXPLAIN ANALYZE를 돌려 keyword 필터는 `BitmapOr`(name trgm + city trgm), 커서+정렬은
> `idx_oversea_performance_start_date_id` Index Scan으로 바뀌는 것을 확인했다. 정렬 인덱스는 키워드가
> 없는 목록 요청에도 매번 쓰인다.

---

### isOpenRun 필터 분기표

| `isOpenRun` 요청값 | WHERE 조건 | 포함 대상 |
|:---:|---|---|
| `null` | `end_date > now OR isOpenRun = true` | 진행 중 일반 공연 + 오픈런 |
| `true` | `isOpenRun = true` | 오픈런만 |
| `false` | `isOpenRun = false AND end_date > now` | 진행 중 일반 공연만 |


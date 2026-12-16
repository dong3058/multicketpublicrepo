# 공연 등록·수정 흐름

---

## 1. CREATE (공연 등록)

일반 공연·오픈런 모두 회차(enableDates)를 직접 지정해 등록하고, 등록과 함께 1번 시즌이 만들어진다.
회차·티켓 종류·할인·좌석 수는 전부 이 시즌에 묶인다. 회차 후보는 `POST /creator/enable-dates/preview`로
요일·시각 패턴에서 미리 계산할 수 있다(`docs/HOLIDAY_FLOW.md`). `ticketInfos`에 같은 `ticketType`,
`enableDates`에 완전히 같은 일시가 있으면 400이고, `ticketOpenDate`는 `현재 시각 ≤ ticketOpenDate < 첫 회차`
(같은 시각도 거부)를 지켜야 한다.

```
POST /creator
        │
        ▼
enableDates 비어 있음 → 400
TicketInfoRequest.assertNoDuplicateType / TicketDate.assertNoDuplicateEnableDates   ← 중복이면 400
PerformanceSeasonService.validateSeasonDates(null, enableDates, now)   ← 현재 이전 회차 → 400
validateTicketOpenDateNotPast(ticketOpenDate)                          ← 현재 시각 이전이면 400
validateTicketOpenDateBeforeFirstTicketDate(ticketOpenDate, enableDates)   ← 첫 회차와 같거나 늦으면 400
        │
        ▼
savePerformance(request, member)       ← Performance 저장 (start_date/end_date = enableDates 최솟값/최댓값, 입력받지 않음)
saveCrewInfos(performance, crewInfos)
        │
        ▼
PerformanceSeasonService.createSeason(performance, 1, ticketOpenDate, amount, enableDates, ticketInfos, discounts)
  ├─ 시즌 시작일·종료일 = enableDates 최솟값·최댓값
  ├─ PerformanceSeason 저장
  └─ [회차·티켓 종류 둘 다 있음]
        TicketInfoJdbcRepository.bulkInsert(performanceId, seasonId, ticketInfos)
        TicketDateJdbcRepository.bulkInsert(performanceId, seasonId, enableDates, amount)
        saveDiscounts(...)                ← §3 Discount 검증
        │
        ▼
PerformanceSeasonService.syncPerformanceSummary(performance)   ← end_date·price·ticketAmount 비정규화
        │
        ▼
OutboxEventPublisher.publish(PERFORMANCE_AUTOCOMPLETE_SYNC, PerformanceAutoCompleteSyncEvent(id))
        │
        ▼  (커밋 → CDC → RabbitMQ outboxEventQueue)
PerformanceAutoCompleteSyncService.sync(id)
  ├─ 없음/삭제됨 → AutoCompleteRedisService.remove(id)
  └─ 그 외      → AutoCompleteRedisService.upsert(id, title, venue)
```

**관련 컴포넌트**
- `PerformanceRegisterService.register` — 공연·출연진·첫 시즌을 한 트랜잭션으로 저장하는 서비스
- `PerformanceSeasonService.createSeason` — 시즌 행과 그 시즌의 티켓 종류·회차·할인을 함께 만드는 공통 헬퍼
- `PerformanceSeasonService.syncPerformanceSummary` — 시즌 값을 `Performance` 목록·검색용 컬럼에 반영
- `PerformanceAutoCompleteSyncService` — 커밋된 공연 상태로 자동완성 인덱스(Redis)를 upsert/remove하는 outbox 소비 서비스(등록·수정·삭제 공통)

> **`Performance.member` 바인딩**: `CreatorService.register()`가 `memberService.securityMemberRead()`로
> 얻은 인증된 회원을 `PerformanceRegisterService.register(request, member)`로 넘기고,
> `savePerformance()`가 `Performance.builder().member(member)...`로 소유자를 설정한다 — 이 바인딩이
> 왜 필요한지는 그 빌더 호출부의 코드 주석 참고.

---

## 2. UPDATE (공연 수정)

메타데이터(제목·시놉시스·이미지·출연진 등)는 언제든 바로 바뀐다. 좌석 수·회차·티켓 종류·할인·예매 가능 일자는 시즌 단위로,
요청의 seasonId로 대상 시즌을 고른다. 시즌은 예매 가능 일자가 지나면 바꿀 수 없다(과거·현재·미래 시즌 공통). seasonId 없이
티켓 값을 보내면 오픈런은 새 시즌을 만들고 일반 공연은 400이다. 회차·티켓 종류·할인은 출연진과 같은 diff 방식(id 없음=추가,
id 있음=변경, deleted=삭제)이고, 시즌 시작일·종료일은 입력받지 않고 회차로 정한다. 새·변경되는 `ticketOpenDate`는
`현재 시각 이후 && 그 시즌 첫 회차 이전`(같은 시각도 거부)이어야 한다.

```
PUT /api/v2/creator/update  (performanceId는 body 필드)
        │
        ▼
findById(performanceId)
seasons = PerformanceSeasonService.getSeasons(performanceId)
        │
        ▼
validateKopisSendToggle   ← 판매 이력(결제 확정 주문)이 있으면 kopisSendEnabled 변경 400(일반·오픈런 공통)
validateKopisExtraInfoLock   ← 일반 공연은 저장된 ticketOpenDate가 지나면 KOPIS 부가 정보(극작가/단독판매/수상실적) 변경 400
        │
        ▼
performance.updateRegistered(...)   ← isOpenRun 포함 메타데이터 즉시 반영. 입력은 Region이라 toArea()로 역변환
updateCrews(performance, crews)     ← [DIFF 패턴]
        │
        ▼
updateTickets(performance, seasons, request, now)
  ├─ [seasonId 있음] updateSeason
  │     ├─ 그 공연 시즌이 아님 → 404
  │     ├─ 티켓 값·ticketOpenDate 변경 없음 → 아무것도 안 함
  │     ├─ 시즌 예매 시작 후 → 400
  │     ├─ PerformanceSeasonService.applySeasonDiff(performance, 이전 시즌, 대상 시즌, ...)   ← §3
  │     ├─ ticketOpenDate 바뀜 → 현재 시각 이전이면 400, 대상 시즌 (첫 회차와 같거나 늦으면 400)
  │     └─ 다음 시즌 첫 회차와 겹치면 400
  ├─ [seasonId 없음 + 티켓 값 없음] → 시즌은 그대로
  └─ [seasonId 없음 + 티켓 값 있음]
        ├─ 시즌 없음 → createSeason(..., 1, ...)   ← ticketOpenDate 현재 이전이면 400(§1과 동일)
        ├─ 일반 공연 → 400 (시즌 추가 불가)
        └─ 오픈런   → PerformanceSeasonService.createNextSeason(...)   ← diff의 추가 항목(id 없음) + ticketOpenDate (§4)
        │
        ▼
PerformanceSeasonService.syncPerformanceSummary(performance)
syncFreeGenre(performance)   ← 활성 시즌 최저가(performance.price)가 0원이면 FREE 장르를 붙이고 아니면 뗀다(§7-3)
        │
        ▼
OutboxEventPublisher.publish(PERFORMANCE_AUTOCOMPLETE_SYNC / PERFORMANCE_DETAIL_CACHE_EVICT)
```

**관련 컴포넌트**
- `PerformanceUpdateService.update` / `updateTickets` / `updateSeason` — seasonId 유무로 시즌 수정·새 시즌 생성을 가르는 진입점
- `PerformanceUpdateService.applyToSeason` / `requireTicketOpenBeforeStart` — 시즌 반영 후 `ticketOpenDate`가
  현재 시각 이후·그 시즌 첫 회차 이전(같은 시각도 거부)인지 검증
- `PerformanceSeasonService.applySeasonDiff` — 예매 전 시즌의 좌석 수·회차·티켓 종류·할인 diff 반영(§3)
- `PerformanceSeasonService.createNextSeason` — 오픈런 다음 시즌 생성
- `TicketDateUpdateRequest` / `TicketInfoUpdateRequest` / `DiscountUpdateRequest` — diff 요청 항목
- `PerformanceMetadataUpdate` — v1·v2 요청이 공유하는 메타데이터 필드 인터페이스(`applyMetadata`가 받음)
- `PerformanceUpdateService.validateKopisExtraInfoLock` — 일반 공연의 저장된 `ticketOpenDate` 경과 여부로
  KOPIS 부가 정보 변경을 잠금(오픈런은 범위 밖)

### v1 수정 (PUT /api/v1/creator/update)

요청 모양은 시즌 도입 전 그대로(티켓 값 전체 목록)다. 메타데이터 처리·마무리는 v2와 같고 티켓 값만 대표 시즌
(`PerformanceSeasonService.resolveCurrent`) 기준으로 처리한다. `startDate`·`schedules`·`openRunEffectiveFrom`은 받기만 하고 쓰지 않는다.

```
PerformanceUpdateService.update(performanceId, PerformanceUpdateRequest)
        │
        ▼
applyMetadata(...)  ← v2와 동일
        │
        ▼
updateTicketsV1(performance, seasons, request, now)
  ├─ TicketInfoRequest.assertNoDuplicateType / TicketDate.assertNoDuplicateEnableDates   ← 중복이면 400
  ├─ 대표 시즌 없음 → createFirstSeasonV1 (티켓 값 있을 때만 1번 시즌 생성)
  └─ 대표 시즌 있음
        ├─ 보낸 목록을 대표 시즌 현재 값과 비교해 diff로 변환 (ticketDateReplaceDiff / ticketInfoReplaceDiff / discountReplaceDiff)
        ├─ 변환 결과 변경 없음 → 아무것도 안 함
        ├─ 대표 시즌 예매 시작 후 → 400 (v2에서 seasonId 지정 안내)
        └─ applyToSeason(...)   ← v2와 같은 시즌 검증 경로 (새 시즌은 만들지 않음)
        │
        ▼
finishUpdate(...)  ← v2와 동일
```

**관련 컴포넌트**
- `PerformanceUpdateService.updateTicketsV1` — v1 전체 목록을 대표 시즌 diff로 바꿔 반영
- `PerformanceUpdateService.applyToSeason` — v1·v2 공통 시즌 반영·검증

---

## 3. 패턴 정리

공연 수정 시 데이터를 저장하는 방식은 두 가지다. **DIFF(출연진)**는 변경된 항목만 골라 추가·수정·
삭제하며 기존 데이터를 최대한 유지한다. **FULL-REPLACE(티켓·할인)**는 기존 목록을 전부 지우고 새
목록을 통째로 다시 저장해, 항목 순서나 개수가 바뀌어도 일관성을 보장한다.

### Crew 수정 — DIFF 패턴

crewId / deleted 필드를 통해 INSERT · UPDATE · DELETE를 구분합니다.

```
PerformanceUpdateService.updateCrews(performance, crews)
        │
        ▼
nextOrderIndex = max(performance.getCrewInfos()[].orderIndex) + 1
        │
        ▼
각 CrewUpdateRequest 순회
  ├─ deleted=true    → crewInfoRepository.deleteById(crewId)
  ├─ crewId != null  → crew.update(name, castStaff, role)                  ← orderIndex 불변
  │                     (imageChanged=true) → crew.updateProfileImage(profileImageUrl)
  └─ crewId == null  → crewInfoRepository.save(new CrewInfo(..., orderIndex=nextOrderIndex++))
```

**관련 컴포넌트**
- `PerformanceUpdateService.updateCrews` — crewId/deleted로 INSERT·UPDATE·DELETE를 분기하는 DIFF 처리

### Crew 조회 — public/admin/creator 공통 응답

```
CrewInfoDto.listFrom(performance.getCrewInfos())
        │
        ▼
CrewInfoDto.sortForDisplay(crewInfos)      ← cast 그룹 먼저, 그룹 내 orderIndex 오름차순
        │
        ▼
CrewInfoDto.from(crew) × n   { crewId, name, imgUrl, castStaff, role }
```

`PerformanceDetail.from`/`AdminPerformanceDetailResponse.of`/`CreatorPerformanceDetailResponse.of`
셋 다 이 하나의 메서드로 크루 목록을 채운다 — public/admin/creator 응답 구분 없이 castStaff·role
모두 담기며, 화면에 무엇을 노출할지는 client가 판단한다.

**관련 컴포넌트**
- `CrewInfoDto.listFrom` — 세 응답이 공유하는 크루 조회·정렬·매핑 진입점

### TicketDate / TicketInfo / Discount 수정 — DIFF 패턴 (시즌 단위, 출연진과 같은 규칙)

예매 전 시즌에만 적용된다. 삭제는 실제 삭제다. 예매 가능 일자 전에는 구매가 막혀(`TicketPurchaseService.validateTicketDateWindow`)
수정 가능한 시즌에는 주문이 없으므로 주문 존재 여부는 조회하지 않는다.

```
PerformanceSeasonService.applySeasonDiff(performance, previous, season, amount, ticketDates, ticketInfos, discounts, now)
  ├─ 전부 null → 아무것도 안 함
  ├─ amount 변경 → 시즌 회차마다 TicketDate.changeCapacity(old, new)   ← 이미 예매된 매수보다 적으면 400
  ├─ ticketInfos  ├─ id 없음 → save        ├─ id → update       └─ id+deleted → delete   (반영 후 0개면 400)
  ├─ ticketDates  ├─ id 없음 → save(현재 이후)
  │               ├─ id(일시 변경) → updateEnableDate(현재 이후)
  │               └─ id+deleted   → delete
  ├─ discounts    ├─ id 없음 → save        ├─ id → update       └─ id+deleted → delete
  │               └─ 반영 후 남은 할인 전체 검증(최대 5개, 값은 시즌 최저가 기준)
  └─ 남은 회차 0개면 400 → validateSeasonDates(previous, 남은 회차) → 시즌 시작일·종료일 재계산
```

### Discount 검증 (등록·수정·다음 시즌 공통)

| 조건 | 에러 |
|------|------|
| 목록 크기 > 9 | `할인은 최대 9개까지 등록할 수 있습니다` |
| PERCENT 값 > 100 | `100을 초과` |
| FIXED 값 > minPrice | `최소 티켓 가격` |

```
minPrice: 등록·새 시즌 → 요청 ticketInfos 중 최솟값
          diff 수정     → 반영 후 그 시즌에 남은 TicketInfo 최솟값
```

**관련 컴포넌트**
- `PerformanceSeasonService.saveDiscounts` / `applyDiscountDiff` — 할인 개수·값 검증 후 시즌에 저장
- `Discount.validate` / `Discount.validateName` — 할인 값·이름 검증

---

## 4. 시즌 (오픈런 다음 시즌 / 조회)

### 다음 시즌 생성

```
PerformanceSeasonService.createNextSeason(performance, previous, ticketOpenDate, amount, enableDates, ticketInfos, discounts, now)
  ├─ enableDates 없음                        → 400
  ├─ ticketOpenDate 없음                     → 400 (새 시즌의 예매 가능 일자)
  ├─ 첫 회차 ≤ now                           → 400
  ├─ 첫 회차 ≤ previous.endDate              → 400 (시즌끼리 겹치지 않음)
  └─ ticketOpenDate > 첫 회차                 → 400
        │
        ▼
amount / ticketInfos / discounts 중 null인 값 → previous 시즌 값을 이어받음
        │
        ▼
createSeason(performance, previous.seasonNo + 1, ticketOpenDate, ...)
```

### 조회 — 시즌 선택 (`seasonId` 쿼리 파라미터)

공개 상세(`GET /api/performances/{id}`), 크리에이터 상세(`GET /creator/detail/{id}`), 관리자 상세
(`GET /admin/performance/detail`), 크리에이터 대시보드·관리자 통계가 선택적 `seasonId`를 받는다.
흐름은 `docs/PERFORMANCE_SEARCH_FLOW.md` §2, `docs/CREATOR_STATS_QUERY_FLOW.md` §1·§1-7 참고.

```
PerformanceSeasonService.select(seasons, seasonId, now)
  ├─ seasonId = null → resolveCurrent(seasons, now)   ← 안 끝난 가장 앞 시즌, 없으면 마지막
  ├─ 그 공연 시즌     → 그 시즌
  └─ 다른 공연 시즌   → 404

TicketAccountService.getTicketAccountByPerformanceId(id, seasonId)   (크리에이터·관리자 상세)
  ├─ TicketInfo / Discount를 공연 단위로 한 번씩 조회 → seasonId로 묶음
  └─ TicketAccountResponse(amount·ticketInfos·discounts = 선택 시즌, selectedSeasonId,
                           seasons = 전체 SeasonDto, 최근 → 지난 시즌, current 표시)
TicketAccountService.getTicketDatesByPerformanceId(id, limitTime, seasonId)   → 선택 시즌 회차만

OrderAdvanceRepositoryImpl.getOrderList / getOrderByPaymentId / getReservationRows / getReservationHistoryRowsForCreator
  └─ order → ticket_date → performance_season left join → 응답에 seasonId·seasonNo(표기용, 시즌 없으면 null)

TicketAccountService.getActiveDiscountsByPerformanceId(id)  (공개 상세 L1 캐시) → current 시즌 할인만
TicketDateDto.seasonId                                         → 회차가 어느 시즌인지 구분
```

### 구매 시 시즌

```
TicketPurchaseService.validateTicketTypes(ticketDate, items)    ← ticketDate.season의 TicketInfo로 타입 검증
TicketInfoRepository.findByTicketDateIdAndTicketType(...)       ← 회차와 같은 시즌의 가격
TicketOrderTransactionService.createOrderAndDeduct              ← 할인 시즌 ≠ 회차 시즌이면 400
TicketDateRepository.increaseAmountLeft(id, qty)                ← 복원 상한 = 시즌 좌석 수
```

**관련 컴포넌트**
- `PerformanceSeason` — 시즌 엔티티(시즌 번호·기간·예매 가능 일자·좌석 수)
- `PerformanceSeasonService.resolveCurrent` — 화면 대표 시즌 선택
- `SeasonDto` — 지난 시즌 포함 시즌별 티켓·할인 응답

### 데이터 모델 — `performance_season`

| 컬럼 | 타입 | 설명 |
|------|------|------|
| `performance_id` | BIGINT | 공연 |
| `season_no` | INT | 1부터, (`performance_id`, `season_no`) 유니크 |
| `start_date` / `end_date` | TIMESTAMP | 시즌 첫 회차(1번 시즌은 공연 시작일) / 마지막 회차 |
| `ticket_open_date` | TIMESTAMP | 이 시각 이후 시즌 값 변경 불가 |
| `amount` | BIGINT | 회차당 좌석 수 |
| `deleted` | BOOLEAN | 공연 삭제 시 soft-delete |

`ticket_info` / `ticket_date` / `discount`에 `season_id`가 추가됐고(정산 완료 표시는 시즌이 아니라 회차의 `ticket_date.settled_at`, `docs/SETTLEMENT_FLOW.md`), `performance_id`는 공연 단위 조회용으로
남아 있다. `Performance`의 `current_season_id`·`start_date`·`ticketOpenDate`·`end_date`·`price`·`ticketAmount`는
모두 활성(대표) 시즌 값이다. 활성 시즌은 "아직 안 끝난 가장 앞 시즌"이라 `end_date`가 지났으면 모든 시즌이 끝난 것이다(`119-add-performance-season.sql`,
`121-add-performance-current-season.sql`).

```
활성 시즌 비정규화 갱신
  ├─ 시즌 생성·수정 → PerformanceSeasonService.syncPerformanceSummary(performance)
  ├─ 매일 00:30 PerformanceSeasonSyncScheduler.syncPastSeasonBoundary()
  │     └─ findPerformanceIdsPastSeasonBoundary(now)   ← end_date < now 이고 안 끝난 시즌이 남은 공연
  │           └─ 공연마다 refreshCurrentSeason(id) → 이 인스턴스 L1 캐시 invalidateAll
  └─ 시간 경과로 시즌 경계를 넘음 → 공개 상세 조회가 감지
        PerformanceService.getPerformanceDetail
          └─ resolveCurrent(seasons, now).id ≠ cached.cachedCurrentSeasonId
                ├─ PerformanceSeasonService.refreshCurrentSeason(id)   ← performance.current_season_id 불일치 시에만 sync
                ├─ PerformanceDetailCacheService.invalidate(id)
                └─ PerformanceDetailCacheService.get(id)               ← 새 활성 시즌 할인으로 다시 적재
```

비정규화 `end_date`를 쓰는 판별:

```
AdminRepository.getDashboard() — 판매중 공연 수
  kopis_id IS NULL AND start_date <= now AND end_date >= now
    └─ KOPIS 공연 제외, 마지막 시즌까지 끝난 오픈런도 제외
```

---

## 5. 예매 가능 일자와 "오픈예정" 판별 (`ticketOpenDate`)

`Performance`는 `start_date`(첫공연 시작일)·`end_date`(마지막 공연일)와 별개로 `ticketOpenDate`
(예매 가능 일자, 활성 시즌 값) 컬럼을 가진다 — 등록·시즌 생성·시즌 수정 모두 `현재 시각 ≤ ticketOpenDate
< 그 시즌 첫 회차`(같은 시각도 거부)를 강제한다(§1, §2, §4). 예매(`TicketPurchaseService.
validateTicketOpen`)는 이 시각 전이면 거부하고, 일반 공연은 이 시각이 지나면 KOPIS 부가 정보
(극작가/단독판매/수상실적) 변경이 잠긴다(§2). 공개 응답의 `isUpcoming`(오픈예정 여부)은 이 값을
조회 시각과 비교해 판별한다.

```
PerformanceService.getPerformanceDetail(id, memberId)
        │
        ▼
performanceDetailCacheService.get(id)   ← 캐시된 PerformanceDetail (ticketOpenDate 포함, 정적 값)
        │
        ▼
isUpcoming = cached.getTicketOpenDate() != null
             && LocalDateTime.now().isBefore(cached.getTicketOpenDate())   ← 캐시 밖에서 매 요청마다 재계산
        │
        ▼
cached.toBuilder().ticketDates(ticketDates).isFavorite(isFavorite).isUpcoming(isUpcoming).build()
```

`PerformanceListDto`는 캐시를 거치지 않고 `Performance` 엔티티로부터 매 요청마다 직접 조립되므로
(`AdvancePerformanceRepository`), `from()` 안에서 바로 `LocalDateTime.now()`와 비교한다.

**관련 컴포넌트**
- `Performance.ticketOpenDate` — 예매 가능 일자 필드(활성 시즌 값), 시즌 비정규화 때 함께 갱신
- `PerformanceRegisterService.validateTicketOpenDateNotPast` / `validateTicketOpenDateBeforeFirstTicketDate` —
  등록 시 예매 가능 일자 시간 순서 검증
- `PerformanceSeasonService.createSeason` / `createNextSeason` / `PerformanceUpdateService.applyToSeason`·
  `requireTicketOpenBeforeStart` — 시즌 생성·수정 시 같은 순서 검증
- `PerformanceUpdateService.validateKopisExtraInfoLock` — 저장된 `ticketOpenDate` 경과 시 KOPIS 부가 정보 잠금
- `TicketPurchaseService.validateTicketOpen` — 예매 가능 일자 전 예매 거부
- `KopisPerformanceItem.toEntity` / `Performance.updatePerformanceIfExist` — KOPIS 연동 공연은
  예매 가능 일자를 별도로 제공받지 않으므로 `ticketOpenDate`를 `start_date`와 동일하게 채움
- `PerformanceDetailCacheService` — `ticketOpenDate`는 캐시하지만(정적 값), 그로부터 매번
  달라지는 `isUpcoming`은 `isFavorite`/`ticketDates`와 같은 이유로 캐시하지 않음(클래스 주석 참고)
- `db/changelog/changes/067-add-ticket-open-date-to-performance.sql` — 기존 공연은
  `start_date`(둘 다 없으면 `now()`)로 백필

---

## 7. KOPIS 수집 장르와 비수집 장르 가리기

클래식·국악·대중음악·무용·서커스/마술·복합(비수집 장르)은 KOPIS 수집을 중단했다. 이미 쌓인 데이터와 수집 단계에서
섞여 들어오는 데이터는 지우지 않고, 공연-장르 연결(`genre_association`)의 `blocked` 플래그로 구분한다.
비수집 장르 연결은 `blocked = TRUE`로 저장되고, 조회는 `blocked = FALSE`인 연결만 본다 — 규칙은
`CollectedGenrePolicy` 한 곳에 모은다.

### 7-1. 수집 (`kopisFetchJob`)

```
BatchConfig.kopisFetchJob
        │
        ▼
KopisJobListener.beforeJob  ← stdate(30일 전)/eddate(오늘)/schedulerRunAt을 ExecutionContext에 저장 (재시작 시 유지)
        │
        ▼
playFetchStep      shcate=AAAA (연극)           ┐
musicalFetchStep   shcate=GGGA (뮤지컬)          │  KopisFetchTasklet — 카테고리당 1회 호출 + upsert
kidsFetchStep      kidstate=Y  (아동)            │  (신규는 bulkInsert, 기존은 dirty-checking)
festivalFetchStep  /prffest    (축제)            ┘
        │       (클래식·국악·대중음악·무용·서커스·복합 전용 Step 7개는 제거)
        ▼
KopisFetchTasklet.mergeMainGenres → resolveGenres
  GenreType.fromKopisGenre(응답 장르명)   ← 비수집 장르 매핑도 유지: 남은 Step 응답에 섞여 오면 그대로 저장
        │
        ▼
Performance.replaceGenres(genres)   (상세 단계 KopisDetailItemProcessor.mergeGenres도 동일)
  GenreAssociation.forPerformance
    └─ blocked = 비수집 장르 여부   (FREE/DAEHAKRO 포함 나머지 장르는 구분 없이 blocked = false)
        │
        ▼
detailManagerStep  ← 상세 수집 파티션 Step
        │
        ▼
detailWorkerStep (파티션별) — KopisDetailItemProcessor: GET /pblprfr/{kopisId}
  └─ 400 BadRequest(KOPIS WAF "Request Blocked")
       ├─ 재시도: 5초 → 10초 지수 백오프, 총 3회 시도
       └─ 그래도 실패 → 그 공연만 건너뜀(SkipListener가 performanceId 경고 로그), 파티션은 계속
            └─ 파티션당 건너뜀 10건 초과 → 파티션 실패(IP 단위 차단 의심)
```

### 7-2. 조회 (목록/검색, 임박, 추천, 자동완성, 상세, 즐겨찾기·차단 목록)

```
요청 (예: GET /api/v1/performances?genre=CLASSICAL)
        │
        ▼
[장르 필터]  genre가 비수집 장르 → 필터 미적용, 응답 appliedGenre = null
             수집 장르면 적용: EXISTS(연결 WHERE blocked = false AND genre_type = ?)
        │
        ▼
[쿼리 조건]  deleted = false  AND  CollectedGenrePolicy.notHiddenKopis
               kopis_id IS NULL                              ← 창작자 공연은 항상 보임
               OR EXISTS(연결 WHERE blocked = false)          ← KOPIS 공연은 차단되지 않은 장르 연결이 있어야 보임
             → 비수집 장르만 붙은 KOPIS 공연, 장르 연결이 없는 KOPIS 공연은 쿼리에서 제외
        │
        ▼
[응답 조립]  blocked = false인 연결만 genres에 싣는다 — 엔티티 기반 응답은 CollectedGenrePolicy.visibleGenres,
             공개 목록·임박 목록은 같은 조건의 페이지 단위 조회(AdvancePerformanceRepository.findVisibleGenres)
             (축제+대중음악 → ["FESTIVAL"])
```

| 조회 | 장르 필터 무시 | 공연 가림 | 장르 표시 정리 | 그 외 |
|---|---|---|---|---|
| 목록/검색 `getPerformances` | O | O | O | |
| 공연임박 `getImminentPerformances` | - | O | O | |
| 추천 `getRecommendPerformance` | - | O | O | 회원 선호 장르에서 비수집 장르 제외 |
| 기본 추천 / 자동완성 적재 | - | O | - | |
| 상세 `isVisible` | - | O (가려지면 404) | O | |
| 즐겨찾기 목록 | O | O | O | |
| 차단 목록 | - | O | - | |

### 7-3. 등록/수정 (창작자)

```
POST 공연 등록   genres       ┐
PUT  공연 수정   addGenres    ┴→ CollectedGenrePolicy.assertSelectable      비수집 장르 포함 시 400
                                  CollectedGenrePolicy.assertFreeNotSelected FREE 포함 시 400
                                  (deleteGenres는 허용)
        │
        ▼
티켓 최저가(minPrice) 계산  ← 요청 ticketInfos의 최솟값 (수정 시 요청에 없으면 현재 값)
        │
        ▼
CollectedGenrePolicy.syncFreeGenre(genres, minPrice)
  ├─ minPrice == 0 → FREE 장르를 붙임 (중복 없이)
  └─ 그 외        → FREE 장르를 뗌 (가격을 모르면 붙이지 않음)
        │
        ▼
Performance.updateGenres   ← 선택 상한(MAX_GENRE_COUNT)은 FREE를 제외하고 센다
```

FREE는 창작자가 고르는 장르가 아니라 가격에서 파생된다. 기준이 목록의 무료 필터(`price=0`, `performance.price` =
티켓 최솟값)와 같아 두 경로가 어긋나지 않는다. KOPIS 공연의 FREE는 기존대로 상세 수집이 가격 문구로 붙인다.

### 7-4. 검색어 (`search_keyword`)

```
기동 시 SearchKeywordInitializer              비수집 장르는 GENRE 검색어로 만들지 않음
기존 DB 행                                   삭제하지 않고 아래에서 걸러냄
GET /keyword (SearchKeywordCacheService)       남아 있어도 비수집 GENRE는 응답에서 제외
관리자 조회 getKeyword                          비수집 GENRE 가림
관리자 저장 updateSearchKeyword                 비수집 GENRE 포함 시 400
```

**관련 컴포넌트**
- `KopisFetchTasklet` — 한 카테고리의 목록을 가져와 upsert하고 메인 장르 연결을 갱신
- `GenreType.fromKopisGenre` — KOPIS 장르 → 서비스 장르 매핑(비수집 장르 매핑도 유지)
- `GenreAssociation.blocked` — 연결을 조회에서 가릴지 여부(비수집 장르 연결 = true). `092-add-blocked-to-genre-association.sql`이 컬럼 추가와 기존 비수집 장르 연결 채우기를 담당(연결 생성 시 값은 `GenreAssociation.forPerformance`가 채움)
- `CollectedGenrePolicy` — 비수집 장르 집합(`NON_COLLECTED`), 보여줄 공연 조건(`notHiddenKopis`), 장르 필터 무시(`isNonCollected`), 응답 장르 정리(`visibleGenres`), 등록/수정 거부(`assertSelectable`), 선호 장르 정리(`collectedOnly`)
- `SearchKeywordInitializer` — 비수집 장르를 GENRE 검색어로 새로 만들지 않음(기존 행은 조회 단계에서 걸러냄)

---

## 8. KOPIS 예매처 링크 (`ticket_links`)

KOPIS 상세는 예매처(`relates`)를 여러 곳 내려준다. 예매처 링크는 배열(`ticket_links text[]`)로 저장하고, 노출 순서는
`KopisTicketLinkPolicy` 한 곳에서 정한다.

```
KopisDetailItemProcessor (detailManagerStep)      KopisTicketLinkBackfillRunner (기동 시 1회성)
  /pblprfr/{kopisId} → relates                      대상: kopis_id 있음 AND ticket_links IS NULL
        │                                             (096 changelog가 KOPIS 공연 전부를 NULL로 비움)
        │                                           대상 조회만 기동 중에, 채우기는 별도 스레드
        │                                             /pblprfr/{kopisId} → relates
        └──────────────────┬──────────────────────────┘
                           ▼
KopisTicketLinkPolicy.arrange
  ├─ 빈 링크·중복 링크 제거
  ├─ 제외   wemakeprice.com, tmon.co.kr, nanumticket.or.kr, ticket.co-star.kr   (하위 도메인 포함, 노출 안 함)
  ├─ 1순위  공공 도메인: .go.kr / .or.kr로 끝나는 호스트
  ├─ 2순위  무료 플랫폼: timeticket.co.kr, playticket.co.kr, maketicket.co.kr,
  │                     booking.kakao.com, tinyticket.net, lgart.com
  └─ 나머지 KOPIS가 준 순서 그대로   (같은 순위 안에서도 KOPIS 순서 유지)
                           │
                           ▼
수집:  Performance.updateDetail(..., ticketLinks, ...)
백필:  UPDATE ... SET ticket_links = ? WHERE id = ? AND ticket_links IS NULL   ← 수집이 먼저 채웠으면 덮지 않음
         ├─ 상세 응답 비어 있음 → 빈 배열
         └─ 상세 조회 실패     → NULL 유지, 다음 기동 때 재시도
```

| 공연 | 096 changelog 처리 |
|---|---|
| 창작자 공연 | 기존 링크 → 원소 1개 배열 (없으면 빈 배열) |
| KOPIS 공연 (종료 여부 무관, 전부) | NULL → 백필 대상 |

**관련 컴포넌트**
- `KopisTicketLinkPolicy` — 예매처 목록의 제외·우선순위·중복 제거 규칙
- `KopisTicketLinkBackfillRunner` — `ticket_links`가 NULL인 KOPIS 공연을 상세 조회로 채우는 일회성 백필(초당 1건 제한을 배치와 공유)
- `Performance.getTicketLinks` — NULL(백필 전)을 빈 목록으로 바꿔 돌려줌
- `PerformanceRegisterService` — 창작자가 입력한 단일 `ticketLink`를 원소 1개 배열로 저장
- `PerformanceDetail` / `AdminPerformanceDetailResponse` — 응답 필드 `ticketLinks`(목록)
- `096-ticket-link-to-array.sql` — `ticket_link` → `ticket_links` 전환과 위 표의 기존 행 처리

---

## 9. 해외 공연 수집과 원본 메타데이터

### 9-1. 수집 (`ticketmasterFetchJob`)

```
TicketmasterScheduler.run()   [kopis.schedule-cron]
        │
        ▼
ticketmasterJobListener.beforeJob  ← startDateTime(현재)/endDateTime(현재+6개월)을 ExecutionContext에 저장 (재시작 시 유지)
        │
        ▼
TicketmasterFetchTasklet
  └─ 국가(US, GB, EU 7개국 — 화면 국가 필터의 주 국가) × 한 달 구간마다 GET /events.json
       (countryCode, sort=date,asc, size=50, page 0~1 — 구간당 최대 100건, 최대 108회)
        ├─ 호출 실패 → 그 구간만 건너뛰고 계속
        ├─ id 기준 중복 제거
        ├─ 신규 회차 → OverseaPerformanceJdbcRepository.bulkInsert  ← attraction_id, venue_id, group_key 포함
        └─ 기존 회차 → OverseaPerformanceJdbcRepository.updateGrouping  ← attraction/venue id, group_key, url 갱신
        │
        ▼
ticketmasterDetailManagerStep (파티션)
  ├─ OverseaDbPartitioner  ← 상세 미수집 회차를 오래된 순으로 실행당 최대 1,200건만 대상, 남은 회차는 다음 실행
  └─ TicketmasterDetailItemProcessor  ← GET /events/{ticketmasterId}
        ├─ OverseaPerformance.updateDetail(...)  ← start_date, end_date(dateTime의 KST 날짜, 없으면 null), sales_* 저장
        └─ OverseaPerformance.applyOrigin(OverseaOriginDates.from(detail), now)  ← 시간대, spanMultipleDays 저장
        │
        ▼
ticketmasterGroupCreateStep → OverseaPerformanceGroupJdbcRepository.insertMissingGroups
  ├─ 회차의 group_key 중 묶음이 없는 키 → batchUpdate INSERT  ← key_type은 키 접두어로
  └─ 이미 묶음이 있는 키 → 건드리지 않음(조회에서 제외, ON CONFLICT DO NOTHING)
        │
        ▼
ticketmasterGroupRefreshManagerStep (파티션 4)
  └─ MinMaxIdPartitioner  ← 전체 묶음의 MIN/MAX(id)를 구간 4개로 나눔 (매 수집마다 전체 재계산)
        │
        ▼
     ticketmasterGroupRefreshWorkerStep (청크 100, 실패한 묶음은 skip, 최대 10건)
       JdbcPagingItemReader  ← 구간 안의 묶음 (id, group_key)
         → OverseaGroupRefreshProcessor  ← 기준일 = Job 시작 시각(schedulerRunAt)의 날짜
              ├─ 키의 회차 조회(findAllByGroupKey) — 없으면 건너뜀(Step 5가 정리)
              ├─ OverseaGroupSnapshot.of(회차들, 기준일)  ← 대표 회차(오늘 이후 가장 가까운 회차)의
              │    url·ticketmaster_id·이름·공연장·start_date, end_date=마지막 회차(하루짜리면 start_date와 같음), event_count
              └─ 다른 묶음(또는 미연결)의 회차 → (회차 → 이 묶음) 연결, (옛 묶음 → 이 묶음) 표시 목록
         → OverseaGroupRefreshWriter  ← 청크 전체를 모아 batchUpdate 3번
              ├─ 묶음 카드 값 UPDATE
              ├─ 회차.group_id UPDATE
              └─ 옛 묶음.merged_into_group_id UPDATE
        │
        ▼
ticketmasterGroupCleanupStep → OverseaGroupCleanupTasklet  ← 모든 파티션이 끝난 뒤 한 번
  └─ 회차가 없는 묶음마다
        ├─ 즐겨찾기 → merged_into_group_id 묶음으로 이동 (그 묶음도 비었으면 따라감)
        │     ├─ 같은 회원이 이미 찜함 → 옮겨오던 찜 삭제, 남는 찜이 지운 찜이면 되살림
        │     └─ 옮겨갈 곳 모름 → soft delete
        └─ 묶음 삭제
```

**관련 컴포넌트**
- `OverseaGroupKey` — 묶음 키 규칙(attraction+venue, 없으면 공연명+venue, venue가 없으면 회차 단독)
- `OverseaGroupKeyType` — 키 접두어(A:/N:/E:)와 1:1인 키 종류, 묶음의 `key_type` 컬럼
- `OverseaPerformanceGroup` — 카드 한 장(묶음). 목록·즐겨찾기·자동완성의 id, 검색 컬럼·인덱스를 가진 조회 전용 테이블
- `OverseaPerformance` — 수집 배치가 파싱한 회차 원본. 조회 API는 읽지 않음
- `TicketmasterBatchConfig` — 수집 Job 5단계(목록 → 상세 → 묶음 생성 → 묶음 재계산 파티션 → 빈 묶음 정리)
- `TicketmasterApiRateLimiter` — Ticketmaster 호출 공유 버킷(서버당 초당 2회). 목록·상세(파티션 4개)·묶음 백필이 함께 씀.
  dev·prod가 같은 키(하루 5,000회)를 쓰므로 서버당 하루 최대 108(목록) + 1,200(상세) = 1,308회, 배포 직후 기동 날만 백필(최대 2,000회)이 더해짐
- `OverseaPerformanceGroupJdbcRepository` — 묶음 생성·카드 값·회차 연결·합병 표시 batchUpdate
- `OverseaGroupSnapshot` — 회차들로 계산한 카드 값(대표 회차 선정 규칙)
- `OverseaGroupRefreshProcessor` / `OverseaGroupRefreshWriter` — 묶음 하나의 계산 / 청크 단위 일괄 저장
- `OverseaGroupRefreshSkipListener` — 실패한 묶음 id 로그·Sentry
- `OverseaGroupCleanupTasklet` — 빈 묶음의 즐겨찾기 이동과 묶음 삭제
- `OverseaAdvanceRepository` — 목록·자동완성·국가 집계를 묶음 테이블에서 조회
- `100-add-oversea-performance-group.sql` — 묶음 테이블·회차 묶음 컬럼 추가, 회차 검색 인덱스를 묶음 테이블로 이관, 묶음 id 시퀀스를 기존 회차 id 위로 이동(데이터 이관은 9-3 백필)

### 9-2. 메타데이터 백필 (`overseaOriginBackfillJob`)

```
OverseaOriginBackfillScheduler.runIfNeeded()   [기동 완료 시 + 매일 04:30]
  └─ origin_synced_at IS NULL 인 행 없음 → 종료
        │
        ▼
전용 스레드에서 Job 실행 (이미 실행 중이면 건너뜀)
        │
        ▼
OverseaOriginBackfillTasklet.execute()   ← 호출 1회가 20건·트랜잭션 1개, 대상이 없을 때까지 반복
  └─ 공연별 GET /events/{ticketmasterId} (250ms 간격)
        ├─ 성공 → OverseaPerformance.applyOrigin  ← 메타데이터 기록, dateTime이 없는 start_date/end_date는 null로 비움
        ├─ 404 → origin_synced_at만 기록
        ├─ 401·403·429 → 이번 실행 종료, 다음 실행에서 이어감
        └─ 그 밖의 실패 → 기록 없이 다음 공연으로, 다음 실행에서 재시도
```

**관련 컴포넌트**
- `OverseaOriginDates` — 상세 응답의 시간대·spanMultipleDays와 dateTime 유무를 담는 값 객체
- `OverseaOriginBackfillScheduler` — 백필 대상이 남아 있으면 전용 스레드에서 Job 실행
- `OverseaOriginBackfillTasklet` — 공연별 재조회와 메타데이터 컬럼 갱신

### 9-3. 공연 묶음 백필 (`overseaGroupBackfillJob`)

```
OverseaGroupBackfillScheduler.runIfNeeded()   [애플리케이션 기동 완료 시 한 번]
  └─ OverseaGroupBackfillJdbcRepository.needsBackfill() 가 false → 종료
       (키·묶음 없는 회차, EVENT 묶음의 미확인 회차, 회차 id를 가리키는 옛 즐겨찾기가 모두 없음)
        │
        ▼
전용 스레드에서 Job 실행 (이미 실행 중이면 건너뜀, 파티션 없음 — id 순 순차 처리)
        │
        ▼
1. overseaGroupBackfillKeyStep → OverseaGroupKeyFillTasklet  ← 500건씩, 페이지마다 트랜잭션 1개
     └─ group_key IS NULL 인 회차 → OverseaGroupKey.of(attraction, venue, 공연명, ticketmasterId) → batchUpdate
        │
        ▼
2. overseaGroupBackfillLinkStep
     ├─ OverseaPerformanceGroupJdbcRepository.insertMissingGroups  ← 묶음 없는 키만 생성
     └─ OverseaGroupBackfillJdbcRepository.linkUnassignedEvents   ← group_id IS NULL 회차를 키의 묶음에 연결
        │
        ▼
3. overseaGroupBackfillCardStep (청크 100)
     JdbcPagingItemReader(event_count = 0 인 묶음) → OverseaGroupRefreshProcessor → OverseaGroupRefreshWriter
        │
        ▼
4. overseaGroupBackfillFavoriteStep → migrateLegacyFavorites
     ├─ 옛 즐겨찾기 = ref_id가 회차 id이고 어떤 묶음 id도 아님 (묶음 id는 기존 회차 id보다 큼)
     ├─ 같은 회원의 찜이 같은 묶음으로 모이면 하나만 남김 (살아 있는 찜 → 이미 묶음을 가리키던 찜 → id 작은 찜)
     └─ ref_id = 그 회차의 group_id  ← 다시 돌아도 이미 묶음 id라 바뀌지 않음
        │
        ▼
   overseaGroupBackfillAutoCompleteStep → AutoCompleteIndex.uploadAutoCompleteData  ← 기동 시 적재 뒤 만든 묶음 반영
        │
        ▼
5. overseaGroupKeyBackfillStep → OverseaGroupKeyBackfillTasklet  ← 20건씩, 실행당 최대 2,000건 — 기존 회차를 한 번에 처리(남거나 429면 다음 기동 때)
     └─ EVENT 묶음의 group_key_synced_at IS NULL 회차별 GET /events/{ticketmasterId}
          ├─ 성공 → attraction/venue id, group_key, group_key_synced_at 을 JDBC로 UPDATE
          │         (venue가 여전히 없으면 키는 E: 그대로, 표시만 남김)
          ├─ 404 → group_key_synced_at만 기록
          ├─ 401·403·429 → 이번 실행 종료, 다음 기동 때 이어감
          └─ 그 밖의 실패 → 기록 없이 다음 회차로, 다음 기동 때 재시도
        │
        ▼
다음 ticketmasterFetchJob의 묶음 재계산·정리 단계(9-1)가 새 키의 묶음으로 합치고 즐겨찾기를 옮김
```

**관련 컴포넌트**
- `OverseaGroupBackfillScheduler` — 백필할 것이 남아 있으면 전용 스레드에서 Job 실행
- `OverseaGroupBackfillBatchConfig` — 백필 Job 5단계 구성
- `OverseaGroupBackfillJdbcRepository` — 백필 대상 조회와 키·연결·즐겨찾기·EVENT 키 JDBC 저장
- `OverseaGroupKeyFillTasklet` — 키 없는 회차에 묶음 키 채우기
- `OverseaGroupKeyBackfillTasklet` — EVENT 묶음 회차의 상세 재조회와 묶음 키 갱신
## 관련 파일 목록

| 파일 | 역할 |
|------|------|
| `performance/service/PerformanceRegisterService.java` | 공연 등록 |
| `performance/service/PerformanceUpdateService.java` | 공연 수정·삭제·탈퇴 정리 |
| `performance/service/PerformanceSeasonService.java` | 시즌 생성·교체·비정규화·활성 시즌 갱신 |
| `performance/service/PerformanceSeasonSyncScheduler.java` | 매일 00:30 시즌 경계를 넘은 공연의 비정규화 동기화 |
| `performance/entity/PerformanceSeason.java` | 시즌 엔티티 |
| `performance/repository/PerformanceSeasonRepository.java` | 시즌 조회·soft-delete |
| `ticket/service/TicketAccountService.java` | 대표 시즌·시즌 목록 조회 |
| `ticket/dto/SeasonDto.java` / `ticket/dto/TicketAccountResponse.java` | 시즌별 티켓·할인 응답(상세) |
| `ticket/dto/SeasonTabDto.java` | 시즌 선택 목록 항목(공개 상세·통계) |
| `db/changelog/changes/119-add-performance-season.sql` | 시즌 테이블 생성·기존 데이터 1번 시즌으로 이전 |
| `db/changelog/changes/120-drop-legacy-open-run-tables.sql` | 옛 오픈런 요일 스케줄·예약 변경 테이블 삭제 |
| `db/changelog/changes/121-add-performance-current-season.sql` | 공연 활성 시즌 id 컬럼 추가·백필 |

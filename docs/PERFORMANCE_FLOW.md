# 공연 등록·수정 흐름

> 파일 위치: `docs/PERFORMANCE_FLOW.md`
> 관련 코드: `com.yeogong.demo.performance.*`, `com.yeogong.demo.ticket.*`, `com.yeogong.demo.creator.*`, `com.yeogong.demo.util.aop.*`
> 설계 이유(시즌 단위로 회차·티켓·할인을 묶은 이유, v1/v2 분기, AopOrder 값의 근거)는 `PerformanceSeason`/`PerformanceUpdateService`/`AopOrder` 클래스 주석에 있다.

## 개요

| 항목 | 값 |
|---|---|
| 판매 단위 | `Performance` → `PerformanceSeason`(1개 이상) → `TicketDate`/`TicketInfo`/`Discount` |
| 시즌 생성 | 등록 시 1번 시즌 자동 생성. 수정 시 `seasonId` 없이 티켓 값을 보내면 오픈런만 새 시즌(일반 공연은 400) |
| 시즌 수정 가능 범위 | `ticketOpenDate`(예매 가능 일자)가 지나지 않은 시즌만(과거·현재·미래 공통, `PerformanceSeason.isTicketOpened`) |
| 비정규화 갱신 | `PerformanceSeasonService.syncPerformanceSummary` — 시즌 생성·수정 직후 + 매일 00:30 `PerformanceSeasonSyncScheduler` + 공개 상세 조회 시 불일치 감지(§4-4) |
| 소유권 검사 | `CheckIsWriterAop`(`@IsWriter`, `AopOrder.ACCESS_CHECK`) — 첫 `Long` 인자를 대상 id로 소유자 비교(§6) |
| 옛 `*Change` 예약·홀수달 배치 | 소스에 없음(제거 확인됨) |

## 1. 등록 — `POST /creator`

```
CreatorService.register(request)                         [@RequireBusinessAuth]
        │
        ▼
PerformanceRegisterService.register(request, member)     [@Transactional]
  ├─ enableDates 비어 있음                                               → 400
  ├─ TicketInfoRequest.assertNoDuplicateType / TicketDate.assertNoDuplicateEnableDates → 400
  ├─ PerformanceSeasonService.validateSeasonDates(null, enableDates, now) → 과거 회차 400
  ├─ ticketOpenDate < now                                                → 400
  └─ ticketOpenDate ≥ 첫 회차(같은 시각 포함)                              → 400
        │
        ▼
savePerformance(request, member)   ← start_date/end_date = enableDates min/max(입력 안 받음)
saveCrewInfos(performance, crewInfos)
        │
        ▼
PerformanceSeasonService.createSeason(performance, 1, ticketOpenDate, amount, enableDates, ticketInfos, discounts)
  └─ [회차·티켓 종류 둘 다 있음] bulkInsert(TicketInfo) → bulkInsert(TicketDate) → saveDiscounts(§3-3 검증)
        │
        ▼
PerformanceSeasonService.syncPerformanceSummary(performance)
        │
        ▼  (커밋 → CDC → RabbitMQ outboxEventQueue)
OutboxEventPublisher.publish(PERFORMANCE_AUTOCOMPLETE_SYNC)
  → PerformanceAutoCompleteSyncService.sync(id) → AutoCompleteRedisService.upsert / remove
```

| 결정 | 내용 |
|---|---|
| `Performance.member` 바인딩 | `CreatorService.register()`가 인증 회원을 `PerformanceRegisterService.register(request, member)`에 넘기고 `savePerformance()`의 빌더가 설정 |
| 받기만 하고 안 씀 | `PerformanceRegisterRequest`/`V2`의 `startDate`, `schedules`(시즌 도입 전 옛 클라이언트 하위호환, §2-2와 같은 패턴) |

**관련 컴포넌트**
- `PerformanceRegisterService.register` — 공연·출연진·첫 시즌을 한 트랜잭션으로 저장
- `PerformanceSeasonService.createSeason` — 시즌 + 회차·티켓 종류·할인 생성 공통 헬퍼(비어 있으면 시즌 행만, 좌석 수 null)
- `PerformanceAutoCompleteSyncService` — 자동완성 Redis 색인 upsert/remove(등록·수정·삭제 공통)

## 2. 수정

### 2-1. v2 — `PUT /api/v2/creator/update`

```
CreatorService.updateV2(performanceId, request)           [@IsWriter(PERFORMANCE)]
        │
        ▼
PerformanceUpdateService.update(performanceId, requestV2) [@Transactional]
  ├─ validateKopisSendToggle    ← 판매 이력(결제 확정 주문) 있으면 kopisSendEnabled 변경 400
  ├─ validateKopisExtraInfoLock ← 일반 공연 + ticketOpenDate 경과 시 KOPIS 부가 정보 변경 400(오픈런 제외)
  ├─ updateRegistered(...) 등 메타데이터 즉시 반영
  └─ updateCrews(§3-1 DIFF)
        │
        ▼
updateTickets(performance, seasons, request, now)
  ├─ [seasonId 있음] updateSeason
  │     ├─ 다른 공연 시즌           → 404
  │     ├─ 값 변경 없음             → 아무것도 안 함
  │     ├─ target.isTicketOpened(now) → 400(IllegalState)
  │     ├─ applySeasonDiff(§3-2)
  │     ├─ ticketOpenDate 변경 → now 이전 400 / 첫 회차 이후(같음 포함) 400
  │     └─ 다음 시즌 첫 회차와 겹침 → 400
  ├─ [seasonId 없음 + 티켓 값 없음] → 시즌 그대로
  └─ [seasonId 없음 + 티켓 값 있음]
        ├─ 시즌 없음 → createSeason(1번)
        ├─ 일반 공연 → 400(시즌 추가 불가)
        └─ 오픈런   → createNextSeason(§4-1, diff의 추가 항목만)
        │
        ▼
syncPerformanceSummary(performance) → syncFreeGenre(performance, §7-3)
        │
        ▼
OutboxEventPublisher.publish(PERFORMANCE_AUTOCOMPLETE_SYNC / PERFORMANCE_DETAIL_CACHE_EVICT)
```

시즌 시작일·종료일은 입력받지 않고 회차(ticketDates)의 min/max로 서버가 계산한다.

**관련 컴포넌트**
- `PerformanceUpdateService.update/updateTickets/updateSeason` — `seasonId` 유무로 시즌 수정·새 시즌 생성을 가르는 진입점
- `PerformanceUpdateService.applyToSeason/requireTicketOpenBeforeStart` — 시즌 반영 후 `ticketOpenDate < 첫 회차`(같은 시각 거부) 검증
- `PerformanceSeasonService.createNextSeason` — 오픈런 다음 시즌 생성
- `PerformanceMetadataUpdate` — v1·v2 공유 메타데이터 인터페이스(`applyMetadata`가 받음)

### 2-2. v1 — `PUT /api/v1/creator/update`

```
CreatorService.update(performanceId, request)             [@IsWriter(PERFORMANCE)]
        │
        ▼
PerformanceUpdateService.update(performanceId, requestV1) [@Transactional]
        │
        ▼  applyMetadata(...)  ← v2와 동일
        │
        ▼
updateTicketsV1(performance, seasons, request, now)
  ├─ assertNoDuplicateType / assertNoDuplicateEnableDates → 400
  ├─ 대표 시즌(resolveCurrent) 없음 → createFirstSeasonV1(1번 시즌, 티켓 값 있을 때만)
  └─ 대표 시즌 있음
        ├─ 보낸 전체 목록 ↔ 대표 시즌 현재 값 → diff로 환산
        │     (ticketDateReplaceDiff / ticketInfoReplaceDiff / discountReplaceDiff, 값 기준 다중집합 매칭)
        ├─ 변경 없음 → 아무것도 안 함
        ├─ current.isTicketOpened(now) → 400(v2에서 seasonId 지정 안내)
        └─ applyToSeason(...)   ← v2와 같은 검증 경로(새 시즌은 안 만듦)
        │
        ▼
finishUpdate(...)  ← v2와 동일
```

| 비고 | 내용 |
|---|---|
| 받기만 하고 안 씀 | `startDate`, `schedules`, `openRunEffectiveFrom`(시즌 도입 전 필드) |
| v1으로 불가 | 새 시즌 생성, 예매 열린 시즌 수정(→ v2 `seasonId` 안내) |

**관련 컴포넌트**
- `PerformanceUpdateService.updateTicketsV1` — 전체 목록을 대표 시즌 diff로 환산
- `PerformanceUpdateService.matchByKey` — 값(key) 기준 다중집합 매칭으로 diff 산출

## 3. 수정 패턴

### 3-1. Crew — DIFF

```
PerformanceUpdateService.updateCrews(performance, crews)
  nextOrderIndex = max(기존 orderIndex) + 1
  ├─ deleted=true    → crewInfoRepository.deleteById
  ├─ crewId != null  → crew.update(name, castStaff, role)  (orderIndex 불변) [imageChanged] → updateProfileImage
  └─ crewId == null  → save(new CrewInfo(..., orderIndex=nextOrderIndex++))
```

조회: `CrewInfoDto.listFrom` → `sortForDisplay`(cast 그룹 먼저, 그룹 내 orderIndex 오름차순) — public/admin/creator 응답 공통(castStaff·role 모두 포함, 노출 여부는 client 판단).

### 3-2. TicketDate/TicketInfo/Discount — DIFF(시즌 단위, Crew와 같은 규칙)

```
PerformanceSeasonService.applySeasonDiff(previous, season, amount, ticketDates, ticketInfos, discounts, now)
  ├─ 전부 null                → 아무것도 안 함
  ├─ amount 변경              → 시즌 회차마다 TicketDate.changeCapacity(old,new)  ← 이미 예매 매수보다 적으면 400
  ├─ ticketInfos  id 없음 save · id 있음 update · id+deleted delete  (반영 후 0개 → 400)
  ├─ ticketDates  id 없음 save(미래만) · id(일시 변경) updateEnableDate(미래만) · id+deleted delete
  ├─ discounts    id 없음 save · id 있음 update · id+deleted delete  (반영 후 남은 할인 전체 재검증, §3-3)
  └─ 남은 회차 0개 → 400 / validateSeasonDates(previous, 남은 회차) → 시작·종료일 재계산
```

삭제는 실제 삭제. 주문 존재 여부는 조회하지 않음 — 예매 가능 일자 전엔 구매가 막혀(`TicketPurchaseService.validateTicketDateWindow`) 수정 가능한 시즌엔 주문이 없다. 판매 가격은 `ticket_purchase_log`에 스냅샷으로 남아 TicketInfo 가격 변경·삭제가 기존 주문에 영향 없다.

### 3-3. Discount 검증(등록·수정·다음 시즌 공통)

| 조건 | 에러 |
|---|---|
| 목록 크기 > 9 | 할인은 최대 9개까지 등록 가능 |
| PERCENT 값 > 100 | 100을 초과 |
| FIXED 값 > minPrice | 최소 티켓 가격 초과 |

minPrice: 등록·새 시즌 = 요청 ticketInfos 최솟값 / diff 수정 = 반영 후 남은 TicketInfo 최솟값.

**관련 컴포넌트**
- `PerformanceSeasonService.saveDiscounts/applyDiscountDiff` — 할인 개수·값 검증 후 시즌에 저장
- `Discount.validate/validateName` — 할인 값·이름 검증

## 4. 시즌

### 4-1. 오픈런 다음 시즌 생성

```
PerformanceSeasonService.createNextSeason(performance, previous, ticketOpenDate, amount, enableDates, ticketInfos, discounts, now)
  ├─ enableDates 없음           → 400
  ├─ ticketOpenDate 없음        → 400
  ├─ 첫 회차 ≤ now              → 400
  ├─ 첫 회차 ≤ previous.endDate → 400(시즌 겹침 금지)
  └─ ticketOpenDate > 첫 회차   → 400
        │
        ▼  amount/ticketInfos/discounts가 null이면 previous 값을 승계
        ▼  createSeason(performance, previous.seasonNo + 1, ...)
```

### 4-2. 조회 — `seasonId` 쿼리 파라미터

```
PerformanceSeasonService.select(seasons, seasonId, now)
  ├─ seasonId = null → resolveCurrent(seasons, now)   ← 안 끝난 가장 앞 시즌, 없으면 마지막
  ├─ 그 공연 시즌     → 그 시즌
  └─ 다른 공연 시즌   → 404
```

적용: 공개 상세(`GET /api/performances/{id}`), 크리에이터 상세(`GET /creator/detail/{id}`), 관리자 상세, 크리에이터 대시보드·관리자 통계
(세부는 `docs/PERFORMANCE_SEARCH_FLOW.md` §2, `docs/CREATOR_STATS_QUERY_FLOW.md` §1·§1-7).

### 4-3. 구매 시 시즌

```
TicketPurchaseService.validateTicketTypes(ticketDate, items)    ← ticketDate.season의 TicketInfo로 타입 검증
TicketInfoRepository.findByTicketDateIdAndTicketType(...)       ← 회차와 같은 시즌의 가격
TicketOrderTransactionService.createOrderAndDeduct              ← 할인 시즌 ≠ 회차 시즌이면 400
TicketDateRepository.increaseAmountLeft(id, qty)                ← 복원 상한 = 시즌 좌석 수
```

### 4-4. 활성 시즌 비정규화 — `performance_season` → `Performance`

```
생성·수정 직후   → PerformanceSeasonService.syncPerformanceSummary(performance)
매일 00:30      → PerformanceSeasonSyncScheduler.syncPastSeasonBoundary()
                    findPerformanceIdsPastSeasonBoundary(now)  ← end_date < now 이고 안 끝난 다음 시즌이 남은 공연
                    공연마다 refreshCurrentSeason(id) → 이 인스턴스 L1 캐시 invalidateAll
시간 경과로 감지 → PerformanceService.getPerformanceDetail
                    resolveCurrent(seasons, now).id ≠ cached.cachedCurrentSeasonId
                      → refreshCurrentSeason(id) → PerformanceDetailCacheService.invalidate/get
```

| 컬럼(`performance_season`) | 설명 |
|---|---|
| `performance_id`, `season_no` | (`performance_id`,`season_no`) 유니크, 1부터 |
| `start_date`/`end_date` | 시즌 회차 min/max(1번 시즌 `start_date` = 공연 시작일) |
| `ticket_open_date` | 이 시각 이후 시즌 값 변경 불가(`isTicketOpened`) |
| `amount` | 회차당 좌석 수 |
| `deleted` | 공연 삭제 시 soft-delete |

`Performance.current_season_id`/`start_date`/`ticketOpenDate`/`end_date`/`price` = 활성 시즌 값(비정규화). 좌석 수(`amount`)는 비정규화하지 않고 `performance_season`에서만 읽는다(§4-5). `end_date` 경과 = 모든 시즌 종료(`AdminRepository.getDashboard` 판매중 판별: `deleted=false AND kopis_id IS NULL AND start_date≤now≤end_date`). `ticket_info`/`ticket_date`/`discount`는 `season_id`만 보유하고 공연은 시즌을 거쳐 찾는다(`performance_id` 비정규화 컬럼은 changelog 130에서 제거 — 공연 단위 조회는 `season_id` 인덱스 + 서브쿼리로 처리). 정산 완료 표시는 시즌이 아니라 회차의 `ticket_date.settled_at`(`docs/SETTLEMENT_FLOW.md`).

**관련 컴포넌트**
- `PerformanceSeasonService.resolveCurrent` — 화면 대표 시즌 선택
- `PerformanceSeasonSyncScheduler` — 매일 00:30 시즌 경계 넘은 공연 일괄 동기화(가벼운 대상 쿼리 + 공연별 트랜잭션)

### 4-5. 좌석 수(`amount`) 조회 — 회차가 속한 시즌 기준

| 용도 | 읽는 값 |
|---|---|
| 재고 복원 상한(`OrderStockJdbcAdapter.releaseOrder`) | 복원하는 회차가 속한 시즌의 `performance_season.amount`(활성 시즌 아님) |
| 구매 시 복원 상한(`TicketDateRepository.increaseAmountLeft`) | 위와 동일 — 회차가 속한 시즌 |
| 관리자 상세·KOPIS 전송(`TicketAccountService.findCurrentSeasonAmount`) | 공연의 활성 시즌(`currentSeasonId`) `amount` |

**관련 컴포넌트**
- `TicketAccountService.findCurrentSeasonAmount` — 활성 시즌 좌석 수 단건 조회(공연에 비정규화된 컬럼 없음, 시즌 삭제 여부 안 가림)

## 5. 예매 가능 일자(`ticketOpenDate`)와 "오픈예정"

| 규칙 | 내용 |
|---|---|
| 검증 | 등록·시즌 생성·시즌 수정 모두 `now ≤ ticketOpenDate < 그 시즌 첫 회차`(같은 시각 거부, §1·§2·§4) |
| 예매 거부 | `TicketPurchaseService.validateTicketOpen` — 이 시각 전이면 거부 |
| KOPIS 잠금 | 일반 공연만, 지나면 극작가/단독판매/수상실적 변경 잠금(§2-1) |
| KOPIS 공연 기본값 | `ticketOpenDate = start_date`(`KopisPerformanceItem.toEntity`/`Performance.updatePerformanceIfExist`) |

```
PerformanceService.getPerformanceDetail(id, memberId)
        │
        ▼
performanceDetailCacheService.get(id)   ← 캐시된 PerformanceDetail(ticketOpenDate 포함, 정적 값)
        │
        ▼
isUpcoming = ticketOpenDate != null && now.isBefore(ticketOpenDate)   ← 캐시 밖, 매 요청 재계산
```

`PerformanceListDto`는 캐시를 거치지 않고 `AdvancePerformanceRepository`가 매 요청 `Performance` 엔티티로 직접 조립한다 — `from()` 안에서 바로 비교.

**관련 컴포넌트**
- `PerformanceDetailCacheService` — `ticketOpenDate`는 캐시, `isUpcoming`은 `isFavorite`/`ticketDates`와 같은 이유로 비캐시(클래스 주석)
- `067-add-ticket-open-date-to-performance.sql` — 기존 공연은 `start_date`(둘 다 없으면 `now()`)로 백필

## 6. 권한 — `@IsWriter` / `AopOrder`

| 항목 | 값 |
|---|---|
| 애스펙트 | `CheckIsWriterAop`, `@Order(AopOrder.ACCESS_CHECK)` |
| 대상 식별 | 메서드 인자 중 첫 `Long` — 없으면 `RuntimeException` |
| `ContentType.PERFORMANCE` | 그 id 공연의 소유자(`PerformancePort.findMemberIdByPerformanceId`) == 로그인 회원 아니면 `AccessForbiddenException` |
| `ContentType.PERFORMANCE_NOTICE` | 그 id 공지가 달린 공연의 소유자(`PerformanceNoticePort.findOwnerIdByNoticeId`) == 로그인 회원 아니면 `AccessForbiddenException` |
| 대상 없음 | `ResourceNotFoundException` |
| 적용 위치 | `CreatorService`(update/updateV2/deletePerformanceInfos/getPerformanceDetail(V2)/getReservationSummary/exportReservationsCsv×2/getReservationList/getAllReservationHistory/markTicketReceivedBulk/getSettlements/getDashboard/getDashboardV2), `PerformanceNoticeService`(create/update/delete/get) |
| 의도적 생략 | `getAllReservationsForCreator`/`getSettlementListForCreator`/`OrderAdvanceRepositoryImpl` 일부 — 조회 조건이 이미 `performance.member.id = 로그인 창작자` AND라 남의 performanceId를 섞어도 빈 결과만 나옴 |

```
ExposeInvocationInterceptor(Spring, HIGHEST_PRECEDENCE)
  └ EMAIL_VERIFIED       — Redis만 보는 이메일 인증, DB 트랜잭션 전에 끝냄
    └ RATE_LIMIT         — 가장 싸게 거절
      └ ACCESS_CHECK     — CheckIsWriterAop 포함, 작성자/계좌 인증 등 권한·자격 검사
        └ DISTRIBUTED_LOCK — 락은 트랜잭션보다 바깥(커밋 후 해제)
          └ TRANSACTION
            └ USER_LOG   — 성공 반환 직후 트랜잭션 안에서 outbox 적재
```

신규 애스펙트에 `HIGHEST_PRECEDENCE`를 쓰면 안 된다 — Spring의 `ExposeInvocationInterceptor`와 겹쳐 `@annotation(x)` 인자 바인딩이 "JoinPointMatch was NOT bound"로 실패한다(`EmailVerifiedAop`가 실제로 이 문제를 냈다, `AopOrder` 클래스 주석).

**관련 컴포넌트**
- `CheckIsWriterAop` — 소유권 검사 애스펙트
- `AopOrder` — 애스펙트·트랜잭션 어드바이저 실행 순서 상수(`EMAIL_VERIFIED`/`RATE_LIMIT`/`ACCESS_CHECK`/`DISTRIBUTED_LOCK`/`TRANSACTION`/`USER_LOG`)

## 7. KOPIS 수집 장르와 비수집 장르 가리기

KOPIS 수집을 중단한 6개 장르(클래식·국악·대중음악·무용·서커스/마술·복합)와, KOPIS 대응값이 없어 선택지에서 뺀 실험창작극까지 합쳐 `CollectedGenrePolicy.NON_COLLECTED` 7종이 "비수집 장르"다. 이미 쌓인 데이터와 수집 단계에서 섞여 들어오는 데이터는 지우지 않고, 공연-장르 연결(`genre_association`)의 `blocked` 플래그로만 구분한다 — 비수집 장르 연결은 `blocked=true`로 저장되고 조회는 `blocked=false`인 연결만 본다.

### 7-1. 수집(`kopisFetchJob`)

```
BatchConfig.kopisFetchJob
        │
        ▼
BatchConfig.KopisJobListener().beforeJob   ← 최초 실행만 ExecutionContext에 저장(재시작 시 유지)
  schedulerRunAt = now, stdate = format(schedulerRunAt), eddate = format(schedulerRunAt + 31일)
  (KOPIS 1회 호출 상한이 31일이라 "오늘 ~ 오늘+31일" 범위 하나로 끝낸다 — 예정작까지 수집)
        │
        ▼
playFetchStep      shcate=AAAA (연극)      ┐
musicalFetchStep   shcate=GGGA (뮤지컬)     │  KopisFetchTasklet — 카테고리당 1회 호출 + upsert
kidsFetchStep      kidstate=Y  (아동)       │  (신규는 bulkInsert, 기존은 dirty-checking)
festivalFetchStep  /prffest    (축제)       ┘
        │  (클래식·국악·대중음악·무용·서커스·복합 전용 Step 7개는 제거)
        ▼
KopisFetchTasklet.mergeMainGenres → resolveGenres
  GenreType.fromKopisGenre(응답 장르명)   ← 비수집 장르 매핑도 유지, 남은 Step 응답에 섞여 오면 그대로 저장
        │
        ▼
Performance.replaceGenres(genres)   (상세 단계는 KopisDetailItemProcessor.mergeGenres도 동일)
  GenreAssociation.forPerformance → blocked = 비수집 장르 여부(FREE/DAEHAKRO 포함 나머지는 false)
        │
        ▼
detailManagerStep(gridSize=4, 파티션) → detailWorkerStep
  KopisDetailItemProcessor: GET /pblprfr/{kopisId}
    └─ 400 BadRequest(KOPIS WAF "Request Blocked")
         ├─ 재시도: 5초 → 10초 지수 백오프, 총 3회
         └─ 그래도 실패 → 그 공연만 건너뜀(SkipListener 경고 로그), 파티션당 skip 10건 초과 → 파티션 실패
        │
        ▼
festivalGroupStep → FestivalGroupingService.regroup(schedulerRunAt 날짜)   (상세: docs/FESTIVAL_GROUP_FLOW.md)
```

### 7-2. 조회(목록/검색, 임박, 추천, 자동완성, 상세, 즐겨찾기·차단 목록)

```
요청(예: GET /api/v1/performances?genre=CLASSICAL)
        │
        ▼
[장르 필터]  genre가 비수집 장르 → 필터 미적용, 응답 appliedGenre=null
             수집 장르면 적용: EXISTS(연결 WHERE blocked=false AND genre_type=?)
        │
        ▼
[쿼리 조건]  CollectedGenrePolicy.notHiddenKopis — deleted=false AND
               (kopis_id IS NULL ← 창작자 공연은 항상 보임
                OR EXISTS(연결 WHERE blocked=false))  ← KOPIS 공연은 차단 안 된 연결이 있어야 보임
             → 비수집 장르만 붙은 KOPIS 공연, 장르 연결 없는 KOPIS 공연은 쿼리에서 제외
        │
        ▼
[응답 조립]  visibleGenres — blocked=false 연결만 genres에 실음(예: 대중음악+축제 공연 → ["FESTIVAL"]만)
```

| 조회 | 장르 필터 무시 | 공연 가림 | 장르 표시 정리 | 그 외 |
|---|---|---|---|---|
| 목록/검색 `getPerformances` | O | O | O | |
| 공연임박 `getImminentPerformances` | - | O | O | |
| 추천 `getRecommendPerformance` | - | O | O | 회원 선호 장르에서 비수집 장르 제외 |
| 기본 추천 / 자동완성 적재 | - | O | - | |
| 상세 `isVisible` | - | O(가려지면 404) | O | |
| 즐겨찾기 목록 | O | O | O | |
| 차단 목록 | - | O | - | |

### 7-3. 등록/수정(창작자)

```
POST 공연 등록   genres       ┐
PUT  공연 수정   addGenres    ┴→ CollectedGenrePolicy.assertSelectable      비수집 장르 포함 시 400
                                  CollectedGenrePolicy.assertFreeNotSelected FREE 포함 시 400
                                  (deleteGenres는 허용)
        │
        ▼
티켓 최저가(minPrice) 계산  ← 요청 ticketInfos 최솟값(수정 시 요청에 없으면 현재 값)
        │
        ▼
CollectedGenrePolicy.syncFreeGenre(genres, minPrice)
  ├─ minPrice == 0 → FREE 장르를 붙임(중복 없이)
  └─ 그 외        → FREE 장르를 뗌(가격을 모르면 붙이지 않음)
        │
        ▼
Performance.updateGenres   ← 선택 상한(MAX_GENRE_COUNT)은 FREE 제외하고 셈
```

FREE는 가격에서 파생되는 장르라 목록의 무료 필터(`price=0`)와 기준이 같다. KOPIS 공연의 FREE는 상세 수집이 가격 문구로 붙인다.

### 7-4. 검색어(`search_keyword`)

```
기동 시 SearchKeywordInitializer              비수집 장르는 GENRE 검색어로 만들지 않음
기존 DB 행                                   삭제하지 않고 아래에서 걸러냄
GET /keyword (SearchKeywordCacheService)       남아 있어도 비수집 GENRE는 응답에서 제외
관리자 조회 getKeyword                          비수집 GENRE 가림
관리자 저장 updateSearchKeyword                 비수집 GENRE 포함 시 400
```

**관련 컴포넌트**
- `KopisFetchTasklet` — 한 카테고리 목록 upsert + 메인 장르 연결 갱신
- `GenreType.fromKopisGenre` — KOPIS 장르 → 서비스 장르 매핑(비수집 장르 매핑도 유지)
- `GenreAssociation.blocked` — 조회에서 가릴지 여부. `092-add-blocked-to-genre-association.sql`이 컬럼 추가·기존 행 채움(연결 생성 시 값은 `GenreAssociation.forPerformance`가 채움)
- `CollectedGenrePolicy` — 비수집 장르 집합(`NON_COLLECTED`)·보여줄 조건(`notHiddenKopis`)·필터 무시(`isNonCollected`)·응답 정리(`visibleGenres`)·등록 거부(`assertSelectable`)·선호 장르 정리(`collectedOnly`) 한곳에 모음

## 8. KOPIS 예매처 링크(`ticket_links`)

KOPIS 상세가 내려주는 예매처(`relates`)를 배열(`ticket_links text[]`)로 저장하고, 노출 순서는 `KopisTicketLinkPolicy` 한 곳에서 정한다.

```
KopisDetailItemProcessor (detailManagerStep)      KopisTicketLinkBackfillRunner(ApplicationRunner, @Order(4), 기동 시 1회)
  /pblprfr/{kopisId} → relates                       ① removeExcludedFromSavedLinks  ← 재조회 없이 로컬에서 정리
        │                                                이미 ticket_links가 채워진 KOPIS 공연 전체 조회
        │                                                KopisTicketLinkPolicy.removeExcluded로 제외 목록에
        │                                                새로 걸린 링크만 걷어냄(재정렬 없음, API 레이트리밋 무관)
        │                                             ② 대상 조회(kopis_id 있음 AND ticket_links IS NULL)는 기동 중,
        │                                                채우기는 별도 스레드에서 /pblprfr/{kopisId} → relates
        └──────────────────┬──────────────────────────────┘
                           ▼
KopisTicketLinkPolicy.arrange
  ├─ 빈 링크·중복 링크 제거
  ├─ 제외   wemakeprice.com, tmon.co.kr, nanumticket.or.kr, ticket.co-star.kr, gongki.com, clipservice.co.kr (하위 도메인 포함)
  ├─ 1순위  공공 도메인: .go.kr / .or.kr로 끝나는 호스트
  ├─ 2순위  무료 플랫폼: timeticket.co.kr, playticket.co.kr, maketicket.co.kr,
  │                     booking.kakao.com, tinyticket.net, lgart.com
  └─ 나머지 KOPIS가 준 순서 그대로(안정 정렬, 같은 순위 안에서도 KOPIS 순서 유지)
                           │
                           ▼
수집:  Performance.updateDetail(..., ticketLinks, ...)
백필:  UPDATE ... SET ticket_links = ? WHERE id = ? AND ticket_links IS NULL   ← 수집이 먼저 채웠으면 덮지 않음
         ├─ 상세 응답 비어 있음 → 빈 배열
         └─ 상세 조회 실패     → NULL 유지, 다음 기동 때 재시도
```

| 공연 | `096` changelog 처리 |
|---|---|
| 창작자 공연 | 기존 링크 → 원소 1개 배열(없으면 빈 배열) |
| KOPIS 공연(종료 여부 무관, 전부) | NULL → 백필 대상 |

**관련 컴포넌트**
- `KopisTicketLinkPolicy` — 예매처 목록의 제외·우선순위·중복 제거 규칙, `removeExcluded`(재조회 없는 사후 정리)
- `KopisTicketLinkBackfillRunner` — 기동 시 제외 목록 재정리 + `ticket_links`가 NULL인 KOPIS 공연 백필(KOPIS 호출은 배치와 같은 `KopisApiRateLimiter` 공유, 초당 1건)
- `Performance.getTicketLinks` — NULL(백필 전)을 빈 목록으로 바꿔 돌려줌
- `096-ticket-link-to-array.sql` — `ticket_link` → `ticket_links` 전환과 위 표의 기존 행 처리

## 9. 해외 공연 수집과 원본 메타데이터

### 9-1. 수집(`ticketmasterFetchJob`)

```
TicketmasterScheduler.run()   [kopis.schedule-cron와 동일 설정값 공유]
        │
        ▼
ticketmasterJobListener.beforeJob  ← startDateTime(현재)/endDateTime(현재+6개월)을 ExecutionContext에 저장(재시작 시 유지)
        │
        ▼
TicketmasterFetchTasklet
  └─ 주 국가 9곳(US, GB, EU_COUNTRIES 7개국) × 한 달 구간마다 GET /events.json
       (countryCode, sort=date,asc, size=50, page 0~1 — 구간당 최대 100건, 최대 9×6×2=108회)
        ├─ 호출 실패 → 그 구간만 건너뛰고 계속
        ├─ id 기준 중복 제거
        ├─ 신규 회차 → OverseaPerformanceJdbcRepository.bulkInsert  ← attraction_id, venue_id, group_key 포함
        └─ 기존 회차 → OverseaPerformanceJdbcRepository.updateGrouping  ← attraction/venue id, group_key, url 갱신
        │
        ▼
ticketmasterDetailManagerStep(파티션 4, 청크 20)
  ├─ OverseaDbPartitioner  ← 상세 미수집 회차를 오래된 순으로 실행당 최대 1,200건만 대상, 남은 회차는 다음 실행
  └─ TicketmasterDetailItemProcessor  ← GET /events/{ticketmasterId}
        ├─ OverseaPerformance.updateDetail(...)  ← start_date, end_date(dateTime의 KST 날짜, 없으면 null), sales_* 저장
        └─ OverseaPerformance.applyOrigin(OverseaOriginDates.from(detail), now)  ← 시간대, spanMultipleDays 저장
        │
        ▼
ticketmasterGroupCreateStep → OverseaPerformanceGroupJdbcRepository.insertMissingGroups
  ├─ 회차의 group_key 중 묶음이 없는 키 → batchUpdate INSERT  ← key_type은 키 접두어로
  └─ 이미 묶음이 있는 키 → 건드리지 않음(ON CONFLICT DO NOTHING)
        │
        ▼
ticketmasterGroupRefreshManagerStep(파티션 4) — MinMaxIdPartitioner, 전체 묶음 MIN/MAX(id)를 구간 4개로(매 수집마다 전체 재계산)
        │
        ▼
     ticketmasterGroupRefreshWorkerStep(청크 100, 실패 묶음 skip 최대 10)
       JdbcPagingItemReader(구간 안 묶음) → OverseaGroupRefreshProcessor(기준일=Job 시작 시각의 날짜)
         ├─ 키의 회차 조회(없으면 건너뜀) → OverseaGroupSnapshot.of(회차들, 기준일)
         │    대표 회차(오늘 이후 가장 가까운 회차)의 url·ticketmaster_id·이름·공연장·start_date,
         │    end_date=마지막 회차(하루짜리면 start_date와 동일), event_count
         └─ 다른/미연결 묶음의 회차 → 연결, 옛 묶음 → 표시
       → OverseaGroupRefreshWriter(청크 전체 batchUpdate 3번: 묶음 카드/회차.group_id/옛 묶음.merged_into_group_id)
        │
        ▼
ticketmasterGroupCleanupStep → OverseaGroupCleanupTasklet(모든 파티션 종료 뒤 한 번)
  └─ 회차 없는 묶음마다
        ├─ 즐겨찾기 → merged_into_group_id 묶음으로 이동(그 묶음도 비었으면 따라감, 중복 찜 정리)
        └─ 묶음 삭제
```

| 설정값 | 값 |
|---|---|
| `TicketmasterApiRateLimiter` | 서버당 초당 2회(Discovery API 키당 초당 5회·하루 5,000회를 dev·prod가 공유, 목록·상세 파티션 4개·백필이 함께 씀) |
| 하루 호출 상한 | 서버당 108(목록) + 1,200(상세) = 1,308회, 배포 직후 기동 날만 백필(최대 2,000회) 추가 |

**관련 컴포넌트**
- `OverseaGroupKey`/`OverseaGroupKeyType` — 묶음 키 규칙(attraction+venue `A:` → 공연명+venue `N:` → 회차 단독 `E:`)과 그 접두어
- `OverseaPerformanceGroup` — 카드 한 장(묶음), 목록·즐겨찾기·자동완성 조회 전용 테이블
- `OverseaPerformance` — 수집 배치가 파싱한 회차 원본(조회 API는 읽지 않음)
- `TicketmasterBatchConfig` — 수집 Job 5단계(목록 → 상세 → 묶음 생성 → 묶음 재계산 파티션 → 빈 묶음 정리)
- `OverseaGroupCleanupTasklet` — 빈 묶음의 즐겨찾기 이동과 묶음 삭제

### 9-2. 메타데이터 백필(`overseaOriginBackfillJob`)

```
OverseaOriginBackfillScheduler.runIfNeeded()   [기동 완료 시 + 매일 04:30]
  └─ origin_synced_at IS NULL 인 행 없음 → 종료
        │
        ▼ 전용 스레드에서 Job 실행(이미 실행 중이면 건너뜀)
        ▼
OverseaOriginBackfillTasklet.execute()   ← 호출 1회가 20건·트랜잭션 1개, 대상 없을 때까지 반복
  └─ 공연별 GET /events/{ticketmasterId} (250ms 간격)
        ├─ 성공 → OverseaPerformance.applyOrigin  ← dateTime 없는 start_date/end_date는 null로 비움
        ├─ 404 → origin_synced_at만 기록
        ├─ 401·403·429 → 이번 실행 종료, 다음 실행에서 이어감
        └─ 그 밖 실패 → 기록 없이 다음 공연으로, 다음 실행에서 재시도
```

### 9-3. 공연 묶음 백필(`overseaGroupBackfillJob`)

```
OverseaGroupBackfillScheduler.runIfNeeded()   [애플리케이션 기동 완료 시 한 번]
  └─ needsBackfill() false → 종료 (키·묶음 없는 회차, EVENT 묶음의 미확인 회차, 회차 id 가리키는 옛 즐겨찾기 모두 없음)
        │
        ▼ 전용 스레드, 파티션 없음(id 순 순차)
1. overseaGroupBackfillKeyStep → OverseaGroupKeyFillTasklet(500건씩, 페이지마다 트랜잭션 1개)
     └─ group_key IS NULL 회차 → OverseaGroupKey.of(attraction, venue, 공연명, ticketmasterId) → batchUpdate
2. overseaGroupBackfillLinkStep
     ├─ insertMissingGroups(묶음 없는 키만 생성)
     └─ linkUnassignedEvents(group_id IS NULL 회차를 키의 묶음에 연결)
3. overseaGroupBackfillCardStep(청크 100) — event_count=0 묶음 → OverseaGroupRefreshProcessor/Writer
4. overseaGroupBackfillFavoriteStep → migrateLegacyFavorites
     ├─ 옛 즐겨찾기 = ref_id가 회차 id이고 어떤 묶음 id도 아님(묶음 id는 기존 회차 id보다 큼)
     ├─ 같은 회원 찜이 같은 묶음으로 모이면 하나만 남김
     └─ ref_id = 그 회차의 group_id
   overseaGroupBackfillAutoCompleteStep → AutoCompleteIndex.uploadAutoCompleteData
5. overseaGroupKeyBackfillStep → OverseaGroupKeyBackfillTasklet(20건씩, 실행당 최대 2,000건)
     └─ EVENT 묶음의 group_key_synced_at IS NULL 회차별 GET /events/{ticketmasterId}
          ├─ 성공 → attraction/venue id, group_key, group_key_synced_at UPDATE
          ├─ 404 → group_key_synced_at만 기록
          ├─ 401·403·429 → 이번 실행 종료
          └─ 그 밖 실패 → 기록 없이 다음 기동 때 재시도
        │
        ▼ 다음 ticketmasterFetchJob의 묶음 재계산·정리(9-1)가 새 키의 묶음으로 합치고 즐겨찾기를 옮김
```

**관련 컴포넌트**
- `OverseaGroupBackfillScheduler`/`OverseaGroupBackfillBatchConfig` — 백필 필요 판정 + Job 5단계 구성
- `OverseaGroupKeyFillTasklet`/`OverseaGroupKeyBackfillTasklet` — 키 채우기 / EVENT 묶음 상세 재조회로 키 갱신

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `domain/.../performance/service/PerformanceRegisterService.java` | 공연 등록 |
| `domain/.../performance/service/PerformanceUpdateService.java` | 공연 수정·삭제·탈퇴 정리 |
| `domain/.../performance/service/PerformanceSeasonService.java` | 시즌 생성·교체·비정규화·활성 시즌 갱신 |
| `domain/.../performance/service/PerformanceSeasonSyncScheduler.java` | 매일 00:30 시즌 경계 동기화 |
| `domain/.../performance/entity/PerformanceSeason.java` | 시즌 엔티티 |
| `domain/.../performance/port/PerformanceSeasonPort.java` | 시즌 조회·soft-delete 포트 |
| `domain/.../creator/service/CreatorService.java` | `@IsWriter` 관문 + 창작자 공연 API 진입점 |
| `domain/.../util/aop/CheckIsWriterAop.java` | 소유권 검사 애스펙트(§6) |
| `domain/.../util/annotation/IsWriter.java`, `util/ContentType.java` | `@IsWriter` 애너테이션·대상 종류 |
| `common/.../util/aop/AopOrder.java` | 애스펙트·트랜잭션 어드바이저 실행 순서 상수(§6) |
| `domain/.../ticket/service/TicketAccountService.java` | 대표 시즌·시즌 목록 조회, 활성 시즌 좌석 수(`findCurrentSeasonAmount`) |
| `domain/.../ticket/service/TicketPurchaseService.java` | 예매 가능 일자·구매 시즌 검증 |
| `domain/.../genre/CollectedGenrePolicy.java` | 비수집 장르 규칙 모음(§7) |
| `domain/.../genre/GenreAssociation.java` | 공연-장르 연결, `blocked` 플래그 |
| `app/.../performance/batch/BatchConfig.java` | KOPIS 수집 Job 구성(§7-1) |
| `app/.../performance/batch/KopisFetchTasklet.java`, `KopisDetailItemProcessor.java` | KOPIS 목록·상세 수집 |
| `app/.../performance/batch/KopisTicketLinkPolicy.java`, `KopisTicketLinkBackfillRunner.java` | 예매처 링크 정리·백필(§8) |
| `domain/.../performance/overseas/domain/OverseaGroupKey.java`, `OverseaGroupKeyType.java` | 해외 공연 묶음 키 규칙(§9) |
| `domain/.../performance/overseas/domain/CountryCode.java` | Ticketmaster 국가 코드, `EU_COUNTRIES` |
| `app/.../performance/overseas/batch/TicketmasterBatchConfig.java`, `TicketmasterFetchTasklet.java` | 해외 공연 수집 Job(§9-1) |
| `app/.../performance/overseas/batch/TicketmasterApiRateLimiter.java` | Ticketmaster 호출 공유 버킷 |
| `app/.../performance/overseas/batch/OverseaOriginBackfillScheduler.java`, `OverseaOriginBackfillTasklet.java` | 메타데이터 백필(§9-2) |
| `app/.../performance/overseas/batch/OverseaGroupBackfillBatchConfig.java` | 공연 묶음 백필(§9-3) |
| `domain/db/changelog/changes/067-add-ticket-open-date-to-performance.sql` | `ticketOpenDate` 컬럼·백필 |
| `domain/db/changelog/changes/092-add-blocked-to-genre-association.sql` | `blocked` 컬럼·기존 행 채움 |
| `domain/db/changelog/changes/096-ticket-link-to-array.sql` | `ticket_link` → `ticket_links` 배열 전환 |
| `domain/db/changelog/changes/100-add-oversea-performance-group.sql` | 해외 공연 묶음 테이블 추가 |
| `domain/db/changelog/changes/119-add-performance-season.sql` | 시즌 테이블 생성·기존 데이터 1번 시즌 이전 |
| `domain/db/changelog/changes/120-drop-legacy-open-run-tables.sql` | 옛 오픈런 요일 스케줄·예약 변경 테이블 삭제 |
| `domain/db/changelog/changes/121-add-performance-current-season.sql` | 공연 활성 시즌 id 컬럼 추가·백필 |
| `domain/db/changelog/changes/129-drop-performance-ticket-amount.sql` | `performance.ticket_amount`(좌석 수 비정규화 컬럼) 삭제 |
| `domain/db/changelog/changes/130-drop-ticket-tables-performance-id.sql` | `ticket_info`/`ticket_date`/`discount`의 비정규화 `performance_id` 컬럼·관련 인덱스 삭제 |

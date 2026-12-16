# 크리에이터 통계쿼리 흐름 (SQL & 흐름도)

> 파일 위치: `docs/CREATOR_STATS_QUERY_FLOW.md`
> 관련 문서: [`CREATOR_STATS_SCHEMA.md`](./CREATOR_STATS_SCHEMA.md) — 아래 쿼리들이 왜 이런 조인
> 구조를 갖는지(비정규화 배경) 설명. 각 쿼리의 세부 설계 이유는 문서가 아니라
> `OrderAdvanceRepositoryImpl`의 각 메서드 주석과 `CreatorReservationDto`/`ReservationOrderAggDto`의
> 필드 주석 참고.

`CreatorController`의 통계/예매자 조회 API는 모두 `CreatorService` → `OrderAdvanceRepositoryImpl`
(QueryDSL) 경로로 DB에서 직접 집계한다. 회차 단위 조회(예매 요약/CSV/간략 리스트)는 오픈런 여부와
무관하게 항상 특정 `ticketDateId` 하나 기준이다(월 전체를 한 번에 집계하던 옛 경로는 제거됨).

---

## 0. 취소·환불 모델 — `Order.paidAmount` / `Order.cancelAmount`

아래 모든 통계·CSV·리스트 쿼리가 이 모델을 전제로 한다. 설계 배경(차등 환불 비율, `asOf` 파라미터화
이유)은 문서가 아니라 `Order.calculateRefundAmount`/`Order.refundRatePercent`/
`Order.getOriginalPaidAmount`의 메서드 주석 참고 — 상세 계산 로직은
[`TICKET_PURCHASE_FLOW_DEV.md` §9](./TICKET_PURCHASE_FLOW_DEV.md)에도 있다.

- **`paidAmount`**: 결제 확정 금액. `SUCCESS`에서는 그대로, 취소되면 환불된 만큼 차감(전액환불이면 0).
- **`cancelAmount`**: 취소/실패로 환불된 금액. 취소 전에는 0.
- **`paidAmount + cancelAmount`**(`Order.getOriginalPaidAmount()`)는 취소 여부와 무관하게 항상
  "원래 결제됐던 총액"과 같다 — 아래 통계·CSV 쿼리가 이 관계를 그대로 활용한다.

---

## 1. 통계 대시보드 — `GET /creator/dashboard/{performanceId}?seasonId=`

```
GET /creator/dashboard/{performanceId}?seasonId={선택}
        │
        ▼
CreatorService.getDashboard(performanceId, seasonId)
        │
        ▼
seasons  = ticketAccountService.findSeasons(performanceId)
sid      = PerformanceSeasonService.select(seasons, seasonId, now).id   ← null이면 대표 시즌, 시즌 없는 공연은 null(공연 전체)
        │
        ├─▶ findDailyBookingTrend(performanceId, sid)   ── 일별 예매 추이 (선택 시즌 회차의 주문)
        │
        ├─▶ findDdayDiffs(performanceId, sid)           ── enable_date/paid_at 조회 후 ChronoUnit.DAYS.between으로 D-Day 차이 계산 (원시값)
        │        │
        │        ▼
        │   buildDdayCounts(diffs)                      ── 앱 레이어: 구간 묶음 없이 D-Day 값별로 그대로 카운트(D-Day 큰 값 → D-0 순)
        │
        ├─▶ getSessionOccupancy(performanceId, sid)      ── 선택 시즌 회차별 정원/판매량
        │
        └─▶ buildBenchmark(performance, performanceId, sid)
                 │
                 ├─▶ getOccupancyRate(performanceId, sid)          ── 내 공연 예매율(선택 시즌)
                 ├─▶ getPeerPerformanceIds(genre, region, excludeId) ── 동일 장르+지역(Region) 공연 ID
                 ├─▶ ticketAccountService.findCurrentSeasonIds(peerIds) ── 피어 공연별 대표 시즌 id
                 └─▶ getAvgOccupancyRateBySeasons(seasonIds)       ── 피어 대표 시즌 평균 예매율
        │
        ▼
CreatorDashboardResponse(..., selectedSeasonId = sid, seasons = SeasonTabDto 목록)
```

**관련 컴포넌트**
- `CreatorService.getDashboard` — 6개 하위 집계 쿼리를 호출해 하나의 대시보드 응답으로 묶는 오케스트레이션 메서드
- `OrderAdvanceRepositoryImpl` — 이 문서의 모든 SQL 집계 쿼리를 QueryDSL로 구현하는 저장소(시즌 필터는
  `orderInSeason`/`ticketDateInSeason`, seasonId=null이면 조건 없음)

### 1-1. 일별 예매 추이 — `findDailyBookingTrend`
```sql
SELECT CAST(o.paid_at AS DATE) AS paid_date, COUNT(o.order_id)
FROM   orders o
WHERE  o.performance_id = :performanceId AND o.paid_at IS NOT NULL
  AND  td.season_id = :seasonId          -- seasonId 있을 때만 (orders → ticket_date 조인)
GROUP BY CAST(o.paid_at AS DATE)
ORDER BY paid_date ASC;
```
결과: `DailyBookingTrendDto(date, count)`

### 1-2. D-Day 분포 — `findDdayDiffs`
```sql
SELECT o.enable_date, o.paid_at
FROM   orders o
WHERE  o.performance_id = :performanceId AND o.paid_at IS NOT NULL AND o.enable_date IS NOT NULL
  AND  td.season_id = :seasonId;         -- seasonId 있을 때만
```
일수 차이는 DB가 아니라 `ChronoUnit.DAYS.between(paidAt.toLocalDate(), enableDate.toLocalDate())`로 자바에서
계산한다 — `CAST(CAST(a AS DATE) - CAST(b AS DATE) AS INTEGER)`를 그대로 넘기면 Hibernate 6가 date -
date를 나노초 duration으로 해석해 INTEGER 캐스팅 시 "integer out of range"가 난다. `o.enable_date`는
`ticket_date` 조인 없이 쓸 수 있는 구매 시점 스냅샷 컬럼([`CREATOR_STATS_SCHEMA.md` §1](./CREATOR_STATS_SCHEMA.md) 참고).

`CreatorService.buildDdayCounts(diffs)`가 이 원시 D-Day 값 목록을 받아 음수(상영일 이후 결제)를 제외하고
값별로 그룹핑해 카운트한다 — 구간 묶음은 하지 않고 표시는 client 몫이다.

결과: `DdayBookingCountDto(dday, count)` — D-Day 값별 1행, 구간 묶음 없음(가장 이른 예매 → D-0 순)

### 1-3. 회차별 점유율 — `getSessionOccupancy`
```sql
SELECT td.id, td.enable_date, s.amount,
       (SELECT COALESCE(SUM(log.count), 0)
        FROM   ticket_purchase_log log JOIN orders o ON log.order_id = o.order_id
        WHERE  o.ticket_date_id = td.id AND o.ticket_order_status = 'SUCCESS') AS sold
FROM   ticket_date td JOIN performance p ON td.performance_id = p.id
       JOIN performance_season s ON td.season_id = s.id
WHERE  p.id = :performanceId AND p.deleted = false
  AND  td.season_id = :seasonId          -- seasonId 있을 때만
ORDER BY td.enable_date ASC;
```
결과: `SessionOccupancyDto(ticketDateId, enableDate, capacity, sold, occupancyRate)` —
`occupancyRate = sold * 100.0 / capacity`는 DTO 생성자에서 파생 계산. `sold`는 `ticket_purchase_log`를
직접 합산한 SUCCESS 판매 수량이다(재고 차감 컬럼 `td.amount_left`는 PENDING 시점에도 이미 줄어들어
"판매" 실적과 다르므로 여기서는 쓰지 않는다).

### 1-4~1-6. 벤치마크(내 예매율 / 동일 장르·지역 피어 평균)
```sql
-- 1-4: 내 예매율 (정원은 회차가 속한 시즌 좌석 수)
SELECT SUM(s.amount), SUM(s.amount - td.amount_left)
FROM ticket_date td JOIN performance p ON td.performance_id = p.id JOIN performance_season s ON td.season_id = s.id
WHERE p.id = :performanceId AND p.deleted = false AND td.season_id = :seasonId;   -- seasonId 있을 때만

-- 1-5: 피어 공연 ID (Region 기준 — Area는 KOPIS 원본 보존용, 비교군 그룹핑엔 쓰지 않는다)
SELECT DISTINCT p.id FROM genre_association ga
JOIN genre_entity ge ON ga.genre_id = ge.id JOIN performance p ON ga.performance_id = p.id
WHERE ge.genre_type IN (:genreTypes) AND p.region = :region AND p.deleted = false AND p.kopis_id IS NULL AND p.id != :excludeId;

-- 1-6: 피어 평균 예매율 (seasonIds = 피어 공연마다 대표 시즌 1개, 시즌 없는 공연은 제외)
SELECT s.id, SUM(s.amount), SUM(s.amount - td.amount_left)
FROM ticket_date td JOIN performance p ON td.performance_id = p.id JOIN performance_season s ON td.season_id = s.id
WHERE td.season_id IN (:seasonIds) AND p.deleted = false
GROUP BY s.id;
-- 앱 레이어: 시즌별 예매율 계산 후 산술 평균 = avgOccupancyRate
```

**응답 종합**: `CreatorDashboardResponse(dailyTrend, ddayDistribution, sessionOccupancy, benchmark, selectedSeasonId, seasons)`

### 1-7. 관리자 공연 통계 — `GET /admin/performance/{performanceId}/statistics?seasonId=`

```
AdminService.getPerformanceStatistics(performanceId, seasonId)
  ├─ sid = PerformanceSeasonService.select(findSeasons(performanceId), seasonId, now).id
  ├─ getSessionStatistics(performanceId, sid)       ── 선택 시즌 회차별 건수·매출
  ├─ getSessionSeatStatistics(performanceId, sid)   ── 선택 시즌 회차별 매수
  └─ AdminPerformanceStatisticsResponse(합계는 선택 시즌 기준, selectedSeasonId, seasons)
```

---

## 2. 예매 요약 — `GET /creator/reservations/{performanceId}/{ticketDateId}`

```
GET /creator/reservations/{performanceId}/{ticketDateId}
        │
        ▼
CreatorService.getReservationSummary(performanceId, ticketDateId)
        │
        ▼
OrderAdvanceRepositoryImpl.getOrderAggsForSummary(performanceId, ticketDateId)
        │
        ▼
ReservationSummaryDto.from(title, aggs)   ← aggs는 0행 또는 1행(회차 하나로 고정), 재그룹핑 없이 매핑
```

**관련 컴포넌트**
- `CreatorService.getReservationSummary` — 회차 하나의 정산 요약을 조립하는 진입점
- `ReservationSummaryDto` — `session`이 리스트가 아닌 단일 객체, 주문 없으면 `null`
- `ReservationSessionSummaryDto` — `ReservationOrderAggDto` 1행을 응답 필드로 그대로 매핑

### 2-1. `getOrderAggsForSummary`
```sql
SELECT o.enable_date, SUM(o.paid_amount), SUM(o.cancel_amount), SUM(COALESCE(o.discount_amount, 0))
FROM   orders o
WHERE  o.ticket_date_id = :ticketDateId
  AND  o.performance_id = :performanceId
  AND  o.ticket_order_status IN ('SUCCESS', 'CANCEL')
GROUP BY o.enable_date;
```
`ticket_date` 조인 없음(`o.enable_date` 스냅샷). `ticket_order_status`는 WHERE 필터에만 쓰이고
GROUP BY에는 없다 — 취소 건은 `paid_amount`가 이미 환불된 만큼 줄어 있어 상태로 나누지 않고 합산해도
"현재 유효한 결제분"만 남는다. `platformFeeRatePercent`/`pgFeeRatePercent`는 DB 값이 아니라
`@Value`로 주입된 환경변수를 쿼리 상수로 얹어 `ReservationOrderAggDto` 생성자에서 수수료를 계산한다.

| 항목 | 값 |
|---|---|
| `session.totalPaymentAmount` | `paidAmount` 그대로(정산 대상 금액) |
| `session.totalRefundAmount` | `cancelAmount` 그대로(표시 전용) |
| `session.totalDiscountAmount` | `discountAmount` 그대로(표시 전용, 이 컬럼이 생기기 전 과거 주문은 0) |
| `session.totalPlatformFee` | `totalPaymentAmount × platform.fee-rate-percent` |
| `session.totalPgFee` | `totalPaymentAmount × pg.fee-rate-percent` |
| `session.finalSettlementAmount` | `totalPaymentAmount − totalPlatformFee − totalPgFee` |

---

## 3. 예매 내역 CSV 내보내기

회차 하나로 좁히는 방식과, 공연 전체(선택적으로 날짜 범위)를 반출하는 방식 두 가지가 있다. 둘 다
`CreatorReservationDto`/`ReservationCsvWriter`를 공유한다.

### 3-1. 회차 단건 — `GET /creator/reservations/export/{performanceId}/{ticketDateId}`

```
GET /creator/reservations/export/{performanceId}/{ticketDateId}
        │
        ▼
CreatorService.exportReservationsCsv(performanceId, ticketDateId)
        │
        ▼
OrderAdvanceRepositoryImpl.getReservationsByTicketDate(performanceId, ticketDateId)
        │
        ▼
ReservationCsvWriter.write(reservations)   ── byte[] (text/csv)
```

```sql
SELECT o.payment_key, m.email, m.phone_number,
       o.enable_date, SUM(log.count),
       o.paid_amount, o.cancel_amount, o.discount_amount,
       o.create_date, o.ticket_order_status
FROM   ticket_purchase_log log
JOIN   orders o  ON log.order_id = o.order_id
JOIN   member m  ON o.member_id = m.id          -- 예매자(구매자)
WHERE  o.ticket_date_id = :ticketDateId
  AND  o.performance_id = :performanceId
  AND  o.ticket_order_status IN ('SUCCESS', 'CANCEL')
GROUP BY o.order_id, m.id, m.email, m.phone_number,
         o.payment_key, o.enable_date, o.paid_amount, o.cancel_amount, o.discount_amount,
         o.create_date, o.ticket_order_status;
```
`ticketDateId`로 이미 공연이 특정되므로 `performance`/creator 조인은 하지 않는다 — CSV 자체에도
공연명/입점사 컬럼은 없다(파일명에 `performanceId`가 이미 들어감). 예매번호는 `order_id`가 아니라
실제 결제 식별자인 `payment_key`(PortOne 결제 ID)를 쓴다. `discount_amount`는 SQL에서 coalesce하지
않고 그대로 조회하며, null이면(이 컬럼이 생기기 전 과거 주문) `CreatorReservationDto` 생성자가 0으로
치환한다.

CSV 컬럼(15개, `ReservationCsvWriter.HEADER`) = NO(순번) · 결제상태(한글) · 예매번호 · 이메일 ·
전화번호(마스킹) · 주문일 · 선택옵션(공연일) · 수량 · 할인가 · 결제금액 · 환불금액 · 취소수수료 ·
멀티켓수수료 · PG수수료 · 최종정산금액. 할인가는 `order.discountAmount`(주문 생성 시점 실제 할인액),
결제금액은 `paidAmount + cancelAmount`(원래 결제됐던 총액)로 서로 다른 값이다.

### 3-2. 공연 단위(전체 회차 또는 날짜 범위) — `GET /creator/reservations/export/{performanceId}`

```
GET /creator/reservations/export/{performanceId}?fromDate=&toDate=
        │
        ▼
CreatorService.exportReservationsCsv(performanceId, fromDate, toDate)
        │
        ▼
OrderAdvanceRepositoryImpl.getReservationsByPerformance(performanceId, fromDate, toDate)
        │
        ▼
ReservationCsvWriter.write(reservations)
```
`fromDate`/`toDate`를 생략하면 공연 전체 회차, 하나 이상 지정하면 `enableDate` 기준 그 범위만
반출한다 — 오픈런처럼 누적 회차가 많은 공연에서 범위를 좁혀 받는 용도.

**관련 컴포넌트**
- `CreatorService.exportReservationsCsv` (2개 오버로드) — 회차 단건/공연 단위 CSV 반출 진입점
- `ReservationCsvWriter` — 조회된 예매 목록을 실무 정산 스펙(15개 컬럼)의 CSV 바이트로 직렬화
- `CreatorReservationDto` — 결제/환불/수수료/최종정산 필드 계산(§0 모델 활용, 필드 주석 참고)

---

## 4. 예매자 리스트 조회 + 티켓 수령 처리

현장에서 "누가 예매했는지" 확인하고 티켓 수령을 체크하는 화면. §2/§3과 달리 커서(`orderId`)
기반 페이지네이션이며, 회차로 좁히거나(회차별 간략 리스트) 좁히지 않을 수 있다(공연 전체 내역).

```
GET /creator/reservations/{performanceId}/{ticketDateId}/list/{cursorId}?ticketReceived=
        │
        ▼
CreatorService.getReservationList(performanceId, ticketDateId, cursorId, ticketReceived)
        │
        ▼
OrderAdvanceRepositoryImpl.getReservationRows(performanceId, ticketDateId, cursorId, ticketReceived)


GET /creator/reservations/{performanceId}/list/{cursorId}?ticketReceived=
        │
        ▼
CreatorService.getAllReservationHistory(performanceId, cursorId, ticketReceived)
        │
        ▼
OrderAdvanceRepositoryImpl.getReservationRows(performanceId, null, cursorId, ticketReceived)   ← ticketDateId=null


PATCH /creator/reservations/{performanceId}/orders/ticket-received   { orderIds: [...] }
        │
        ▼
CreatorService.markTicketReceivedBulk(performanceId, orderIds)
        │
        ▼
orderIds 순회 (하나 실패해도 나머지 계속 처리)
        │
        ├─▶ orderRepository.findById(orderId)
        │      └─ 없음 → 실패 목록에 추가("존재하지 않는 주문입니다.")
        │
        ├─▶ order.getPerformance().getId() == performanceId ?
        │      └─ No → 실패 목록에 추가("해당 공연의 주문이 아닙니다.")
        │
        ▼  Yes
        Order.markTicketReceived(now)
          ├─ ticketReceived == true?        → 실패 목록에 추가(재처리 불가, 불가역)
          ├─ ticketOrderStatus != SUCCESS?  → 실패 목록에 추가
          └─ enableDate가 오늘이 아님?       → 실패 목록에 추가
        │
        ▼
BulkTicketReceivedResponse(succeededOrderIds, failed)
```

**관련 컴포넌트**
- `CreatorService.getReservationList`/`getAllReservationHistory` — 회차 단건/공연 전체 예매+취소 내역 조회, `ticketReceived`로 수령/미수령만 선택 필터링
- `OrderAdvanceRepositoryImpl.getReservationRows` — `ticketDateId` null 여부로 필터를 좁히는 단일 쿼리, `orderId` 커서 페이지네이션(limit 11로 조회해 `hasNext` 판별)
- `CreatorService.markTicketReceivedBulk` — 주문 id 목록을 한 번의 호출로 처리하는 일괄 티켓 수령 API(단건 API는 없음). 원자적 롤백 대신 항목별 성공/실패를 모두 반환
- `Order.markTicketReceived` — SUCCESS·실공연 당일·최초 1회라는 방어로직을 갖는 상태 변경 메서드

### 4-1. `getReservationRows`
```sql
SELECT o.order_id, perf.id, perf.title, perf.venue_name, o.enable_date,
       m.name, m.phone_number, SUM(log.count),
       o.applied_discount_type, o.applied_discount_value, COALESCE(o.discount_amount, 0),
       o.ticket_order_status, o.ticket_received
FROM   ticket_purchase_log log
JOIN   orders o        ON log.order_id = o.order_id
JOIN   member m         ON o.member_id = m.id
JOIN   performance perf ON o.performance_id = perf.id
WHERE  o.performance_id = :performanceId
  AND  o.order_id > :cursorId
  AND  o.ticket_order_status IN ('SUCCESS', 'CANCEL')
  [AND o.ticket_date_id = :ticketDateId]     -- ticketDateId가 주어졌을 때만
  [AND o.ticket_received = :ticketReceived]  -- ticketReceived가 주어졌을 때만
GROUP BY o.order_id, perf.id, perf.title, perf.venue_name, o.enable_date, m.name, m.phone_number,
         o.applied_discount_type, o.applied_discount_value, o.discount_amount,
         o.ticket_order_status, o.ticket_received
ORDER BY o.order_id ASC
LIMIT 11;
```
결과: `CreatorReservationRowDto` 최대 11건 조회 → 11번째 존재 여부로 `hasNext` 판별 후 10건만 반환
(`CreatorReservationListResponse(reservations, hasNext, appliedTicketDateId, appliedTicketReceived)`).
`ticketReceived` 필터는 서버에서 직접 거른다 — 앱이 전체를 받아 클라이언트에서 나누면 커서
페이지네이션과 섞여 한 페이지가 필터링 후 비어 보이는 문제가 있었다.

---

## 5. 전체 예매자 통합 목록 — `GET /creator/reservations/list/{cursorId}`

§4와 달리 공연 하나로 좁히지 않고, 로그인한 창작자가 등록한 **모든 공연**에 걸친 예매+취소 내역을
한 목록으로 합쳐서 조회한다. `performanceId`를 선택적으로 넘기면 그중 하나로 좁혀볼 수도 있다.
**커서가 `orderId`가 아니라 offset(건너뛴 개수)** 이라는 점이 §4와 다르다 — 정렬 옵션 중 `orderId`
순서와 일치하지 않는 것(공연일 기준 정렬)이 있어, offset 기반이어야 어떤 정렬이든 페이지가
정확하게 이어진다.

```
GET /creator/reservations/list/{cursorId}?performanceId=&ticketReceived=&sort=
        │
        ▼
CreatorService.getAllReservationsForCreator(cursorId, performanceId, ticketReceived, sort)
        │
        ▼
OrderAdvanceRepositoryImpl.getReservationHistoryRowsForCreator(creatorId, performanceId, offset, ticketReceived, sort)
        │
        ▼
assignGenresToReservationHistoryRows(page)   ── 페이지의 performanceId만 모아 장르(최대 3개) 2차 조회 후 채움
```

**관련 컴포넌트**
- `CreatorService.getAllReservationsForCreator` — 소유권 조건이 항상 `performance.member.id = 로그인한 창작자`로 걸려 별도 `@IsWriter` 없이도 안전
- `OrderAdvanceRepositoryImpl.getReservationHistoryRowsForCreator` — creatorId 기준으로 전체 공연을 합쳐 조회, `sort`에 따라 `ORDER BY`를 다르게 구성, offset 기반 페이지네이션(limit 11)
- `CreatorReservationHistoryRowDto` — 포스터/장르/결제수단/D-day를 포함하는 이 화면 전용 응답 행(§4의 `CreatorReservationRowDto`와 별개)
- `ReservationHistorySortOption` — `PERFORMANCE_DATE_ASC`/`PERFORMANCE_DATE_DESC`/`BOOKING_DATE_ASC`(기본값)/`BOOKING_DATE_DESC` 4개 중 1개

### 5-1. `getReservationHistoryRowsForCreator`
```sql
SELECT o.order_id, perf.id, perf.title, perf.poster_url, perf.venue_name, o.enable_date,
       o.ticket_order_status, m.name, SUM(log.count), m.phone_number, o.payment_method
FROM   ticket_purchase_log log
JOIN   orders o        ON log.order_id = o.order_id
JOIN   member m         ON o.member_id = m.id
JOIN   performance perf ON o.performance_id = perf.id
WHERE  perf.member_id = :creatorId
  AND  o.ticket_order_status IN ('SUCCESS', 'CANCEL')
  [AND perf.id = :performanceId]           -- performanceId가 주어졌을 때만
  [AND o.ticket_received = :ticketReceived] -- ticketReceived가 주어졌을 때만
GROUP BY o.order_id, perf.id, perf.title, perf.poster_url, perf.venue_name, o.enable_date,
         o.ticket_order_status, m.name, m.phone_number, o.payment_method
ORDER BY <sort에 따라 enable_date 또는 order_id 오름/내림차순>
OFFSET :offset LIMIT 11;
```
`daysUntilPerformance`(D-day)는 DB 값이 아니라 `CreatorReservationHistoryRowDto` 생성자에서
`enableDate`와 오늘 날짜 차이로 계산한다.

---

## 참고 — 정산 조회는 이 문서 범위 밖

`GET /creator/settlement/{performanceId}/{ticketDateId}`(단건)와
`GET /creator/settlement/list/{cursorId}`(창작자 전체 정산 목록)는 실시간 집계가 아니라, 이미
배치로 생성된 `Settlement` 행을 `SettlementAdvanceRepository`로 조회만 한다 — 정산이 어떻게
생성되는지는 [`SETTLEMENT_FLOW.md`](SETTLEMENT_FLOW.md) 참고.

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `creator/CreatorController.java` | 이 문서의 GET/PATCH 엔드포인트 |
| `creator/CreatorService.java` | 각 엔드포인트의 오케스트레이션 메서드 |
| `payment/repository/OrderAdvanceRepositoryImpl.java` | 이 문서의 모든 QueryDSL 집계 쿼리 |
| `creator/ReservationOrderAggDto.java`, `ReservationSummaryDto.java`, `ReservationSessionSummaryDto.java` | §2 응답 DTO |
| `creator/CreatorReservationDto.java`, `ReservationCsvWriter.java` | §3 CSV 응답/직렬화 |
| `creator/CreatorReservationRowDto.java`, `CreatorReservationListResponse.java` | §4 리스트 응답 |
| `creator/BulkTicketReceivedRequest.java`, `BulkTicketReceivedResponse.java` | §4 일괄 티켓 수령 처리 요청/응답 |
| `creator/CreatorReservationHistoryRowDto.java`, `CreatorReservationHistoryResponse.java`, `ReservationHistorySortOption.java` | §5 전체 예매자 통합 목록 응답 |
| `payment/entity/Order.java` | `calculateRefundAmount`/`getOriginalPaidAmount`/`markTicketReceived` |

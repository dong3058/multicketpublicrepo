# 크리에이터 통계 쿼리 흐름

> 파일 위치: `docs/CREATOR_STATS_QUERY_FLOW.md`
> 관련 문서: [`CREATOR_STATS_SCHEMA.md`](./CREATOR_STATS_SCHEMA.md)(테이블·비정규화 구조),
> [`TICKET_PURCHASE_FLOW_DEV.md`](./TICKET_PURCHASE_FLOW_DEV.md) §9(환불 비율 계산)
> 설계 이유는 `OrderAdvanceRepositoryImpl`·`CreatorReservationDto`·`ReservationOrderAggDto`의
> 클래스·메서드 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| 조회 경로 | `CreatorController`/`CreatorV2Controller`/`AdminController` → `CreatorService`/`AdminService` → `OrderAdvanceRepositoryImpl`(QueryDSL/네이티브 SQL) |
| 회차 단위 조회(예매 요약/CSV/간략 리스트) | 항상 `ticketDateId` 하나 기준(오픈런도 동일, 월 전체 집계 없음) |
| 결제·환불 모델 | `paidAmount`=결제 확정액(취소 시 환불분 차감), `cancelAmount`=환불액, `paidAmount+cancelAmount`=원 결제 총액(`Order.getOriginalPaidAmount`) |
| 수수료 모델 | 단일 `settlement.fee-rate`(기본 6.5%)만 적용. `pgFee`/`totalPgFee`는 하위 호환용으로 항상 0(`@Deprecated` 표시) |
| 시즌 필터 | v1 대시보드·관리자 통계는 `seasonId` 선택(없으면 대표 시즌). v2 대시보드는 시즌 미지원(공연 전체 고정) |
| D-Day 집계 | DB에서 `GROUP BY (enable_date - paid_at)`로 집계(주문별 행 전송 없음) |

---

## 1. 통계 대시보드 v1 — `GET /creator/dashboard/{performanceId}?seasonId=`

```
GET /creator/dashboard/{performanceId}?seasonId={선택}
        │
        ▼
CreatorService.getDashboard(performanceId, seasonId)   [@IsWriter, readOnly]
        │
        ├─ seasons = ticketAccountService.findSeasons(performanceId)
        ├─ sid = PerformanceSeasonService.select(seasons, seasonId, now).id   ← null이면 대표 시즌(시즌 없는 공연은 null=공연 전체)
        │
        ├─▶ OrderAdvanceRepositoryImpl.findDailyBookingTrend(performanceId, sid)
        │        SELECT CAST(paid_at AS DATE), COUNT(*) FROM orders
        │        WHERE performance_id=? AND paid_at IS NOT NULL [AND td.season_id=?]
        │        GROUP BY date ORDER BY date ASC
        │
        ├─▶ OrderAdvanceRepositoryImpl.countPaidOrdersByDday(performanceId, sid)   (네이티브 SQL)
        │        SELECT CAST(enable_date AS DATE) - CAST(paid_at AS DATE) AS dday, COUNT(*)
        │        FROM orders WHERE performance_id=? AND paid_at/enable_date IS NOT NULL [AND td.season_id=?]
        │        GROUP BY dday
        │        │
        │        ▼
        │   CreatorService.buildDdayBuckets(Map<dday, count>)   ── 구간 묶음(표 참고), d<0 제외
        │
        ├─▶ OrderAdvanceRepositoryImpl.getSessionOccupancy(performanceId, sid)
        │        회차별 capacity(td.season.amount)·sold(SUCCESS 티켓 수량 서브쿼리 합)
        │
        └─▶ CreatorService.buildBenchmark(performance, performanceId, sid)
                 ├─▶ getOccupancyRate(performanceId, sid)                 ── 내 예매율(선택 시즌)
                 ├─▶ getPeerPerformanceIds(genreTypes, region, excludeId) ── 동일 장르+Region, KOPIS 제외
                 ├─▶ ticketAccountService.findCurrentSeasonIds(peerIds)   ── 피어 공연별 대표 시즌 id
                 └─▶ getAvgOccupancyRateBySeasons(seasonIds)              ── 피어 시즌별 예매율 산술 평균
        │
        ▼
CreatorDashboardResponse(dailyTrend, ddayDistribution, sessionOccupancy, benchmark, selectedSeasonId, seasons)
```

| D-Day 구간(`buildDdayBuckets`) | 조건(d = enable_date − paid_at, 일수) |
|---|---|
| `D-30+` | d ≥ 30 |
| `D-14~29` | 14 ≤ d ≤ 29 |
| `D-7~13` | 7 ≤ d ≤ 13 |
| `D-2~6` | 2 ≤ d ≤ 6 |
| `D-1` | d = 1 |
| `D-0(당일)` | d = 0 |

**관련 컴포넌트**
- `CreatorService.getDashboard` — 1.0.0 계약 유지용 v1 엔드포인트, D-Day는 구간 묶음으로 응답
- `OrderAdvanceRepositoryImpl.countPaidOrdersByDday` — `date - date` 네이티브 SQL(Hibernate 6가 HQL의 날짜 뺄셈을 나노초 duration으로 해석해 INTEGER 캐스팅 시 오류가 나 네이티브 쿼리 사용)
- `OrderAdvanceRepositoryImpl` — 시즌 필터는 `orderInSeason`/`ticketDateInSeason`(seasonId=null이면 조건 없음)

## 2. 통계 대시보드 v2 — `GET /api/v2/creator/dashboard/{performanceId}`

```
GET /api/v2/creator/dashboard/{performanceId}
        │
        ▼
CreatorService.getDashboardV2(performanceId)   [@IsWriter, readOnly]  ── seasonId 파라미터 없음(공연 전체 고정)
        │
        ├─▶ findDailyBookingTrend(performanceId, null)
        ├─▶ countPaidOrdersByDday(performanceId, null)
        │        │
        │        ▼
        │   CreatorService.buildDdayCounts(Map<dday, count>)   ── 구간 묶음 없이 d≥0 값별 그대로, d 내림차순(가장 이른 예매 → D-0)
        ├─▶ getSessionOccupancy(performanceId, null)
        └─▶ buildBenchmark(performance, performanceId, null)
        │
        ▼
CreatorDashboardResponseV2(dailyTrend, ddayDistribution, sessionOccupancy, benchmark)
```

| 결정 | 내용 |
|---|---|
| v1 vs v2 | v1은 베이스라인 계약 유지(구간 묶음 + 시즌 선택), v2(#154)는 구간 없는 D-Day 값별 카운트 + 시즌 미지원 |

**관련 컴포넌트**
- `CreatorV2Controller.getDashboard` — `/api/v2/creator/dashboard/{performanceId}`, seasonId 파라미터 없음
- `CreatorService.buildDdayCounts` — `DdayBookingCountDto(dday, count)` 리스트, client가 표시(구간화) 담당

## 3. 관리자 공연 통계 — `GET /admin/performance/{performanceId}/statistics?seasonId=`

```
GET /admin/performance/{performanceId}/statistics?seasonId={선택}
        │
        ▼
AdminService.getPerformanceStatistics(performanceId, seasonId)   [readOnly, 소유권 검증 없음 — 전체 공연 조회 가능]
        │
        ├─ sid = PerformanceSeasonService.select(findSeasons(performanceId), seasonId, now).id
        ├─▶ OrderAdvanceRepositoryImpl.getSessionStatistics(performanceId, sid)
        │        order를 LEFT JOIN(주문 0건 회차도 포함) — 회차별 예매/취소 건수, paidAmount 합
        ├─▶ OrderAdvanceRepositoryImpl.getSessionSeatStatistics(performanceId, sid)
        │        ticket_purchase_log 조인 — 회차별 totalSoldSeats(SUCCESS)/currentReservationSeats(PENDING+SUCCESS)
        │        (건수·매출 쿼리와 분리한 이유: 로그 조인을 같이 하면 fan-out으로 order 레벨 집계가 중복 합산됨)
        │
        ▼
AdminSessionStatisticsDto.of(orderStats, seatStats, seasonStartDate, now)   ── 회차마다 병합
  remainingSeats = max(capacity − currentReservationSeats, 0)
  AdminSaleStatus = Java에서 now 기준 판매예정/판매중/판매종료 계산(DB 쿼리 아님)
        │
        ▼
AdminPerformanceStatisticsResponse.of(performance, sessions, selectedSeasonId, seasons)
```

**관련 컴포넌트**
- `AdminService.getPerformanceStatistics` — 창작자 대시보드와 달리 `@IsWriter` 없음(관리자는 전체 공연 조회)
- `AdminSessionOrderStatsDto`/`AdminSessionSeatStatsDto` — 건수·매출과 매수를 분리 집계한 중간 DTO

---

## 4. 예매 요약 — `GET /creator/reservations/{performanceId}/{ticketDateId}`

```
GET /creator/reservations/{performanceId}/{ticketDateId}
        │
        ▼
CreatorService.getReservationSummary(performanceId, ticketDateId)   [@IsWriter, readOnly]
        │
        ▼
OrderAdvanceRepositoryImpl.getOrderAggsForSummary(performanceId, ticketDateId)
  SELECT enable_date, SUM(paid_amount), SUM(cancel_amount), SUM(COALESCE(discount_amount,0))
  FROM orders WHERE ticket_date_id=? AND performance_id=? AND status IN (SUCCESS, CANCEL)
  GROUP BY enable_date   ── 상태로 나누지 않음(취소 건은 paid_amount가 이미 환불분만큼 줄어 있어 합산해도 유효분만 남음)
        │
        ▼
ReservationSummaryDto.from(title, aggs)   ← 0행(주문 없음→session=null) 또는 1행(회차 하나로 고정)
```

| 필드(`ReservationSessionSummaryDto`) | 계산 |
|---|---|
| `totalPaymentAmount` | `SUM(paidAmount)`(정산 대상) |
| `totalRefundAmount` | `SUM(cancelAmount)`(표시 전용) |
| `totalDiscountAmount` | `SUM(discountAmount)`(표시 전용, 컬럼 생기기 전 과거 주문 0) |
| `feeRate` | `settlement.fee-rate`(기본 6.5, 정산 배치와 동일 설정키) |
| `totalPlatformFee` | `SettlementMemo.calculateFee(totalPaymentAmount, feeRate)` |
| `totalPgFee` | 항상 0(하위 호환, `@Deprecated`) |
| `finalSettlementAmount` | `totalPaymentAmount − totalPlatformFee − totalPgFee` |

**관련 컴포넌트**
- `CreatorService.getReservationSummary` — 회차 하나의 정산 요약 조립 진입점
- `ReservationOrderAggDto`/`ReservationSessionSummaryDto` — DB 합산 1행을 응답 필드로 그대로 매핑(재그룹핑 없음)

---

## 5. 예매 내역 CSV 내보내기

회차 하나(`/export/{performanceId}/{ticketDateId}`)와 공연 단위(`/export/{performanceId}?fromDate=&toDate=`) 두 경로가 `writeReservationsCsv`를 공유한다.

```
GET /creator/reservations/export/{performanceId}/{ticketDateId}   GET /creator/reservations/export/{performanceId}?fromDate=&toDate=
        │                                                                 │
        ▼                                                                 ▼
exportReservationsCsv(performanceId, ticketDateId, openOutput)    exportReservationsCsv(performanceId, fromDate, toDate, openOutput)
        │  [@IsWriter 통과 뒤 컨트롤러가 응답 헤더(파일명) 확정 → openOutput.get()]
        │  [@Transactional(NOT_SUPPORTED) — 응답을 다 쓸 때까지 커넥션을 붙잡지 않음]
        ▼
writeReservationsCsv(openOutput, fetchChunks)
        │
        ├─ ReservationCsvWriter.writeHeader(writer)   ── UTF-8 BOM + 헤더 1회
        ▼
forEachReservationChunkByTicketDate / forEachReservationChunkByPerformance   (chunkSize=1,000)
  order_id 키셋 커서(WHERE order_id > :last ORDER BY order_id LIMIT 1000)로 이어 읽기
  ── IN(...) 1,000개 방식은 플래너가 해시조인을 골라 로그 테이블 전체를 훑어 느렸음(옛 방식 제거)
        │
        ▼ (묶음마다)
toReservationDtos(rows, condition)
  └─▶ findDiscountSummaries(condition.and(order_id BETWEEN 첫 행 ~ 끝 행))   ── 묶음 범위로만 좁혀 재조회(IN 1,000개 느림, §위와 같은 이유)
        ticket_pur_chase_log를 order_id로 묶어 AppliedDiscountNames.joinWithCount
        ▼
ReservationCsvWriter.writeRows(writer, chunk, nextNo) → OutputStream에 바로 flush(byte[] 전체 적재 없음)
```

| # | 컬럼 | 값 |
|---|---|---|
| 1 | NO | 순번 |
| 2 | 결제상태 | 한글(`TicketOrderStatus.getKoreanName`) |
| 3 | 예매번호 | `order.paymentKey`(PortOne 결제 ID, `order_id` 아님) |
| 4 | 이메일 | 탈퇴 시 주문 스냅샷 |
| 5 | 전화번호 | 마스킹(`***-****-뒤4자리`) |
| 6 | 주문일 | `order.createDate` |
| 7 | 선택옵션 | `order.enableDate`(공연일) |
| 8 | 수량 | `ticket_purchase_log.originalCount` 합 |
| 9 | 할인가 | `discountAmount`(과거 주문 0) |
| 10 | 결제금액 | `paidAmount + cancelAmount`(원 결제 총액) |
| 11 | 환불금액 | `cancelAmount` |
| 12 | 취소수수료 | CANCEL이면 `paidAmount`(환불 후 잔액), SUCCESS면 0 |
| 13 | 수수료율 | `feeRate`(예: `6.5%`) |
| 14 | 수수료 | `platformFee` |
| 15 | 최종정산금액 | `paidAmount − platformFee` |
| 16 | 할인명 | `AppliedDiscountNames.joinWithCount` — "할인명+매수"를 `" / "`로 이어붙임(예: `국가유공자2 / 학생1`), 할인 없으면 공란 |

**관련 컴포넌트**
- `CreatorService.exportReservationsCsv`(2개 오버로드) — 스트리밍 반출 진입점, 힙 사용량이 청크 크기(1,000)에 고정
- `OrderAdvanceRepositoryImpl.forEachReservationChunk*` — 주문 id 키셋 커서로 묶음 단위 조회
- `OrderAdvanceRepositoryImpl.findDiscountSummaries` — 주문 id별 할인 요약 맵 조립, 취소 주문도 `originalCount`로 매수를 센다
- `ReservationCsvWriter` — 헤더 1회 + 행 묶음을 `Writer`에 직접 flush

---

## 6. 예매자 리스트 조회 + 티켓 수령 처리

회차로 좁히거나(간략 리스트) 좁히지 않을 수 있는(공연 전체) `orderId` 커서 페이지네이션.

```
GET /creator/reservations/{performanceId}/{ticketDateId}/list/{cursorId}?ticketReceived=
        │
        ▼
getReservationList(performanceId, ticketDateId, cursorId, ticketReceived)
        │
        ▼
OrderAdvanceRepositoryImpl.getReservationRows(performanceId, ticketDateId, cursorId, ticketReceived)
  WHERE performance_id=? AND order_id>:cursorId AND status IN (SUCCESS, CANCEL)
    [AND ticket_date_id=?]                 ── ticketDateId 주어졌을 때만
    [AND ticket_received=? AND status=SUCCESS]  ── ticketReceived 주어졌을 때만(수령 여부는 SUCCESS에만 의미)
  ORDER BY order_id ASC LIMIT 11                ── 11번째 존재 여부로 hasNext
        │
        ▼ (페이지 확정 뒤)
findDiscountSummaries(order_id IN 페이지의 주문 id들) → CreatorReservationRowDto.assignDiscountSummary(...)


GET /creator/reservations/{performanceId}/list/{cursorId}?ticketReceived=
        │
        ▼
getAllReservationHistory(performanceId, cursorId, ticketReceived)
        │
        ▼
OrderAdvanceRepositoryImpl.getReservationRows(performanceId, null, cursorId, ticketReceived)   ← ticketDateId=null(회차 전체)


PATCH /creator/reservations/{performanceId}/orders/ticket-received   { orderIds: [...] }
        │
        ▼
CreatorService.markTicketReceivedBulk(performanceId, orderIds)   [@IsWriter]
        │
        ▼  orderIds 순회(하나 실패해도 나머지 계속 처리)
        ├─▶ orderPort.findById(orderId) 없음 → 실패("존재하지 않는 주문입니다.")
        ├─▶ order.performance.id != performanceId → 실패("해당 공연의 주문이 아닙니다.")
        ▼
        Order.markTicketReceived(now)
          ├─ 이미 true → 실패(재처리 불가, 불가역)
          ├─ status != SUCCESS → 실패
          └─ enableDate가 오늘 아님 → 실패
        │
        ▼
BulkTicketReceivedResponse(succeededOrderIds, failed)
```

**관련 컴포넌트**
- `OrderAdvanceRepositoryImpl.getReservationRows` — `ticketDateId` null 여부로 조건만 좁히는 단일 쿼리, limit 11로 `hasNext` 판별, 확정된 페이지에만 `findDiscountSummaries`로 `discountSummary` 채움(§5와 조립 규칙 동일)
- `CreatorService.markTicketReceivedBulk` — 단건 API 없이 일괄 처리, 원자적 롤백 대신 항목별 성공/실패 반환
- `Order.markTicketReceived` — SUCCESS·실공연 당일·최초 1회 방어로직을 갖는 상태 변경 메서드

---

## 7. 전체 예매자 통합 목록 — `GET /creator/reservations/list/{cursorId}`

§6과 달리 공연 하나로 좁히지 않고 창작자가 등록한 **모든 공연**의 예매+취소 내역을 합쳐 조회한다. `cursorId`는 `orderId`가 아니라 **offset**(건너뛴 개수) — 정렬 옵션 중 `enableDate` 기준 정렬이 있어 offset이어야 어떤 정렬이든 페이지가 정확히 이어진다.

```
GET /creator/reservations/list/{cursorId}?performanceId=&ticketReceived=&sort=
        │
        ▼
CreatorService.getAllReservationsForCreator(cursorId, performanceId, ticketReceived, sort)
  소유권 조건이 항상 perf.member.id = 로그인 창작자 id로 걸려 별도 @IsWriter 불필요
        │
        ▼
OrderAdvanceRepositoryImpl.getReservationHistoryRowsForCreator(creatorId, performanceId, offset, ticketReceived, sort)
  WHERE perf.member_id=:creatorId AND status IN (SUCCESS, CANCEL)
    [AND perf.id=:performanceId] [AND ticket_received=:ticketReceived AND status=SUCCESS]
  ORDER BY <sort> OFFSET :offset LIMIT 11
        │
        ▼
assignGenresToReservationHistoryRows(page)   ── 페이지의 performanceId만 모아 장르(최대 N개) 2차 조회 후 채움
```

| `sort`(`ReservationHistorySortOption`) | 정렬 |
|---|---|
| `BOOKING_DATE_ASC`(기본값) | `order_id ASC` |
| `BOOKING_DATE_DESC` | `order_id DESC` |
| `PERFORMANCE_DATE_ASC`/`DESC` | `enable_date` [+ `order_id ASC`] |
| `BUYER_NAME_ASC` | `buyer_name ASC NULLS LAST` + `order_id ASC`(컬럼 추가 전 과거 주문은 맨 뒤) |

**관련 컴포넌트**
- `OrderAdvanceRepositoryImpl.getReservationHistoryRowsForCreator` — offset 기반 페이지네이션(limit 11), `CreatorReservationHistoryRowDto`에 포스터·장르·결제수단·D-day 포함
- `assignGenresToReservationHistoryRows` — 장르를 메인 집계에 조인하지 않고 2차 조회로 채움(fan-out 방지)

---

## 참고 — 정산 조회는 이 문서 범위 밖

`GET /creator/settlement/{performanceId}/{ticketDateId}`·`GET /creator/settlement/list/{cursorId}`는 실시간 집계가 아니라 배치로 생성된 `Settlement` 행을 `SettlementAdvanceRepository`로 조회만 한다 — 생성 흐름은 [`SETTLEMENT_FLOW.md`](SETTLEMENT_FLOW.md) 참고.

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `creator/controller/CreatorController.java`, `CreatorV2Controller.java` | §1·§4~§7 엔드포인트(v1), §2 대시보드(v2) |
| `admin/AdminController.java` | §3 관리자 공연 통계 엔드포인트 |
| `creator/service/CreatorService.java` | 각 엔드포인트 오케스트레이션, D-Day 구간화(`buildDdayBuckets`/`buildDdayCounts`), 벤치마크 조립 |
| `admin/service/AdminService.java` | §3 오케스트레이션 |
| `payment/repository/OrderAdvanceRepositoryImpl.java` | 이 문서의 모든 QueryDSL/네이티브 SQL 집계 쿼리 |
| `creator/dto/CreatorDashboardResponse.java`, `CreatorDashboardResponseV2.java` | §1·§2 응답(v1=구간 묶음, v2=값별 카운트) |
| `creator/dto/DailyBookingTrendDto.java`, `DdayBookingBucketDto.java`, `DdayBookingCountDto.java`, `SessionOccupancyDto.java`, `BenchmarkDto.java` | §1·§2 하위 집계 DTO |
| `admin/dto/AdminPerformanceStatisticsResponse.java`, `AdminSessionStatisticsDto.java`, `AdminSessionOrderStatsDto.java`, `AdminSessionSeatStatsDto.java`, `AdminSaleStatus.java` | §3 응답/집계 DTO |
| `creator/dto/ReservationOrderAggDto.java`, `ReservationSummaryDto.java`, `ReservationSessionSummaryDto.java` | §4 응답 DTO(수수료 계산 포함) |
| `creator/dto/CreatorReservationDto.java`, `creator/service/ReservationCsvWriter.java` | §5 CSV 행 DTO·직렬화 |
| `creator/dto/CreatorReservationRowDto.java`, `CreatorReservationListResponse.java` | §6 리스트 응답 |
| `ticket/policy/AppliedDiscountNames.java`(domain) | §5·§6 `discountSummary`(할인명+매수) 조립 — 전체 설명은 [`TICKET_PURCHASE_FLOW_DEV.md`](TICKET_PURCHASE_FLOW_DEV.md) §1-a |
| `creator/dto/BulkTicketReceivedRequest.java`, `BulkTicketReceivedResponse.java` | §6 일괄 티켓 수령 요청/응답 |
| `creator/dto/CreatorReservationHistoryRowDto.java`, `CreatorReservationHistoryResponse.java`, `creator/ReservationHistorySortOption.java` | §7 전체 예매자 통합 목록 응답 |
| `payment/entity/Order.java` | `getOriginalPaidAmount`/`calculateRefundAmount`/`markTicketReceived` |
| `settlement/SettlementMemo.java` | `calculateFee` — §4·§5 수수료 계산식(정산 배치와 공유) |

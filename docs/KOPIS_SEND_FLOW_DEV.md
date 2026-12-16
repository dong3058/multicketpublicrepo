# KOPIS 데이터 송신(kopisrest) 흐름

공연예술 통합전산망(KOPIS) "수신용 Web서비스(kopisrest)"로 결제/집계 데이터를 POST 전송하는
배치다. 기존 `kopis.*`(공연정보를 받아오는 OpenAPI, GET/XML, `performance.service.KopisScheduler`)
와는 완전히 별개의 연동이다.

**전송 대상**: 창작자가 등록/수정 시 KOPIS 전송을 켠 공연(`Performance.kopisSendEnabled=true`)의
인앱 주문만 보낸다. KOPIS에서 받아온 공연(`kopisId` 있음)은 제외하고, 0원 주문은 포함한다. 이 공연
조건은 ticketList Reader SQL과 집계 쿼리(`getOrderIdRange`/`getAggregates`)에 똑같이 들어 있다.
전송 여부는 판매 이력이 생기면 바꿀 수 없다(`PerformanceUpdateService.validateKopisSendToggle`).

## 1. 일단위 배치 — ticketList + dailysumList

```
KopisSendScheduler.runKopisDailyJob()  [cron "0 0 0 * * *", 매일 00:00 — KOPISREST_SCHEDULE_ENABLED=false면 꺼짐]
        │
        ▼
kopisDailyJob
  └─ KopisDailyBatchConfig.kopisDailyJobListener().beforeJob()
       └─ targetDate = 어제 (JobExecutionContext에 1회만 계산, 재시작 시 유지)
        │
        ▼
ticketExtractManagerStep  [4-way 파티션 — order_id 범위]
  └─ KopisIdRangePartitioner(KopisOrderQueryRepository.getOrderIdRange(targetDate))   (전송 on 공연만)
        │  Worker × 4 (skip 없음 — 실패 시 retry 3회·지수 백오프, 소진되면 Step 실패 → 재시작으로 복구)
        ▼
   JdbcPagingItemReader(order_id, 전송 on·kopis_id 없는 공연만) → KopisTicketExtractItemProcessor.process()
     └─ KopisTicketExtractionService.stage(orderId, targetDate)
          ├─ resolveEventTypes() — paidAt/cancelAt을 독립 OR 판정, 같은 날 둘 다 해당하면 "1"/"2" 둘 다
          └─ buildItems(order, ntssOrCancl) — TicketPurChaseLog.originalCount 기준 티켓 1매씩 분할
               ├─ 정가 비례로 금액 배분(마지막 장이 반올림 잔액 흡수), ticketInnb=orderId+"-"+순번
               ├─ KopisTicketItemMapper.toTicketListItem(order, purchaseLog, ticketInnb, amount, ntssOrCancl)
               └─ 매 장마다 KopisOutboundItem 저장 (gubun=TICKET_LIST, status=PENDING, sortKey=orderId)
        │
        ▼
ticketListSendStep   [Tasklet 1회 = 청크 1개 = 트랜잭션 1개, 남았으면 CONTINUABLE로 반복]
  └─ KopisSendService.sendTicketListChunk(targetDate)
       ├─ 대상 0건 / 전부 SENT → 호출 생략, FINISHED
       └─ PENDING sortKey 오름차순 1000건 → KopisrestClient.sendTicketList()   [HTTP]
            ├─ 0000/1020/1012 → markSent + KopisTransmissionLog(SUCCESS, 실제 코드) — 청크 트랜잭션과 함께 커밋
            └─ 그 외 → recordFailure(REQUIRES_NEW, FAIL 독립 커밋) + 예외 → 청크 롤백 → Step 실패(재시작 시 PENDING부터)
        │
        ▼
dailySumExtractManagerStep  [4-way 파티션 — performance_id 범위]
  └─ Worker × 4: KopisSummaryExtractTasklet.execute()   (전송 on 공연만, 삭제된 공연도 포함 — ticketList와 대상 일치)
       └─ KopisSummaryExtractionService.stageAggregates(DAILY_SUM, targetDate, ...)
            ├─ 파티션 범위에 이미 스테이징된 집계가 있으면 건너뜀(같은 날짜 재실행 시 중복 방지)
            └─ KopisOrderQueryRepository.getAggregates()   (orders 기준 — 주문의 공연·회차 id·회차일 스냅샷으로 묶음, ticketList와 같은 컬럼)
                 → KopisSummaryItemMapper.toSummaryItem()
                 → KopisOutboundItem 저장 (sortKey=ticketDateId)
        │
        ▼
dailySumSendStep
  └─ KopisSendService.sendDailySumList(targetDate)
       ├─ 0건이면 KopisSummaryItemMapper.toDummyItem() 1건 선삽입
       └─ ticketList와 같은 청크 단위 반복 → KopisrestClient.sendDailySumList()
```

**관련 컴포넌트**
- `KopisSendScheduler` — 일/월 배치 트리거(`@Scheduled`)
- `KopisDailyBatchConfig` — `kopisDailyJob`의 Step 4개 구성
- `KopisIdRangePartitioner` — [minId, maxId] 범위를 4등분하는 범용 Partitioner
- `KopisOrderQueryRepository` — Order/TicketDate/Performance QueryDSL 조회(ID 범위, 집계)
- `KopisTicketExtractionService` — 주문 1건 → ticketList 항목 스테이징
- `KopisSummaryExtractTasklet` — performance_id 파티션 구간 하나를 집계하는 Worker Tasklet
- `KopisSummaryExtractionService` — 공연·회차 집계 → dailysum/monthlysum 항목 스테이징
- `KopisSendService` — 스테이징된 항목을 1000건 단위로 순차 전송 + 전송 이력 기록
- `KopisTicketItemMapper` / `KopisSummaryItemMapper` — 도메인 → kopisrest item 매핑(일부 필드 TODO)
- `KopisrestClient` — kopisrest HTTP POST 호출, statusCode 분기
- `KopisOutboundItem` — 추출된 전송 항목 스테이징 테이블
- `KopisTransmissionLog` — 청크 단위 전송 감사 로그

## 2. 월단위 배치 — monthlysumList

```
KopisSendScheduler.runKopisMonthlyJob()  [cron "0 0 0 1 * *", 매월 1일 00:00 — KOPISREST_SCHEDULE_ENABLED=false면 꺼짐]
        │
        ▼
kopisMonthlyJob
  └─ KopisMonthlyBatchConfig.kopisMonthlyJobListener().beforeJob()
       └─ targetMonth = 전월 1일 (JobExecutionContext에 1회만 계산, 재시작 시 유지)
        │
        ▼
monthlySumExtractManagerStep  [4-way 파티션 — performance_id 범위]
  └─ Worker × 4: KopisSummaryExtractTasklet.execute()
       └─ KopisSummaryExtractionService.stageAggregates(MONTHLY_SUM, targetMonth, 전월 1일~말일)   (같은 달 재실행 시 이미 스테이징된 파티션은 건너뜀)
        │
        ▼
monthlySumSendStep
  └─ KopisSendService.sendMonthlySumList(targetMonth)
       ├─ 0건이면 더미 1건 선삽입, 헤더는 1/1/1(일별은 0/0/0 — 월별은 0 헤더가 1015, 빈 목록이 1002로 거절됨)
       └─ ticketList와 같은 청크 단위 반복 → KopisrestClient.sendMonthlySumList()
```

**관련 컴포넌트**
- `KopisMonthlyBatchConfig` — `kopisMonthlyJob`의 Step 2개 구성(1절 컴포넌트 재사용)

## 3. 데이터 모델

### kopis_outbound_item

| 컬럼 | 타입 | 설명 |
|---|---|---|
| gubun | VARCHAR(20) | TICKET_LIST / DAILY_SUM / MONTHLY_SUM |
| target_date | DATE | 대상 영업일(월단위는 대상월 1일) |
| sort_key | BIGINT | 전송 순서 기준(ticketList=orderId, 집계=ticketDateId) |
| payload | TEXT | item 1건의 JSON 직렬화 |
| status | VARCHAR(10) | PENDING / SENT |

### kopis_transmission_log

| 컬럼 | 타입 | 설명 |
|---|---|---|
| gubun | VARCHAR(20) | TICKET_LIST / DAILY_SUM / MONTHLY_SUM |
| target_date | DATE | 대상 영업일(월단위는 대상월 1일) |
| from_cnt / to_cnt | INTEGER | 청크 분할전송 구간 |
| status | VARCHAR(10) | SUCCESS / FAIL |
| status_code / status_msg | VARCHAR / TEXT | kopisrest 응답 |
| attempt_at | TIMESTAMP | 전송 시도 시각 |

## 4. 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `kopisrest/batch/KopisSendScheduler.java` | 일/월 배치 cron 트리거 |
| `kopisrest/batch/KopisDailyBatchConfig.java` | 일단위 Job/Step 구성 |
| `kopisrest/batch/KopisMonthlyBatchConfig.java` | 월단위 Job/Step 구성 |
| `kopisrest/batch/KopisIdRangePartitioner.java` | ID 범위 4등분 Partitioner |
| `kopisrest/batch/KopisTicketExtractItemProcessor.java` | ticketList 추출 Processor |
| `kopisrest/batch/KopisSummaryExtractTasklet.java` | 집계 추출 Worker Tasklet |
| `kopisrest/service/KopisTicketExtractionService.java` | 주문 1건 → ticketList 스테이징 |
| `kopisrest/service/KopisSummaryExtractionService.java` | 집계 → dailysum/monthlysum 스테이징 |
| `kopisrest/service/KopisSendService.java` | 스테이징 데이터 순차·분할 전송 |
| `kopisrest/mapper/KopisTicketItemMapper.java` | Order → TicketListItem 매핑(일부 TODO) |
| `kopisrest/mapper/KopisSummaryItemMapper.java` | 집계 → SummaryItem 매핑(일부 TODO) |
| `kopisrest/client/KopisrestClient.java` | kopisrest HTTP 클라이언트 |
| `kopisrest/config/KopisrestConfig.java` | RestTemplate/Client Bean |
| `kopisrest/config/KopisrestProperties.java` | accessKey/기관코드 설정값 |
| `kopisrest/repository/KopisOrderQueryRepository.java` | Order/TicketDate/Performance QueryDSL 조회 |
| `kopisrest/repository/KopisOutboundItemRepository.java` | 스테이징 테이블 리포지토리 |
| `kopisrest/repository/KopisTransmissionLogRepository.java` | 전송 이력 리포지토리 |
| `kopisrest/entity/KopisOutboundItem.java` | 스테이징 엔티티 |
| `kopisrest/entity/KopisTransmissionLog.java` | 전송 이력 엔티티 |

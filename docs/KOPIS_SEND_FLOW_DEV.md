# KOPIS 데이터 송신(kopisrest) 흐름

> 파일 위치: `docs/KOPIS_SEND_FLOW_DEV.md`
> 관련 코드: `com.yeogong.demo.kopisrest.*`
> 공연정보를 받아오는 반대 방향 연동(`kopis.*` OpenAPI, GET/XML, `KopisScheduler`)은 `PERFORMANCE_FLOW.md` 참고. 완전히 별개 연동이다.
> 설계 이유(재시작 시 중복 INSERT 방지, 더미 헤더 분기 등)는 각 클래스·메서드 주석에 있다.

## 개요

| 항목 | 값 |
|---|---|
| 연동 대상 | kopisrest(KOPIS 수신용 Web서비스) — 결제/집계 데이터 POST |
| 전송 대상 공연 | `Performance.kopisSendEnabled=true` AND `kopisId IS NULL`(KOPIS 수집 공연 제외), 0원 주문도 포함 |
| 전송 여부 변경 잠금 | 판매 이력(결제 확정 주문, 취소 포함)이 하나라도 있으면 `PerformanceUpdateService.validateKopisSendToggle`이 400 |
| 부가 정보 변경 잠금 | 일반 공연은 예매 오픈 시각 경과 후 극작가/단독판매/수상실적 변경 시 `validateKopisExtraInfoLock`이 400(오픈런 제외) |
| 스케줄 on/off | 환경변수 `KOPISREST_SCHEDULE_ENABLED`(미설정 시 켜짐) — `false`면 일/월 스케줄과 기동 시 1회 실행(§3) 모두 꺼짐. Job 빈 자체는 남음 |
| 일단위 cron | `0 0 0 * * *`(매일 00:00) — 대상일 = 어제 |
| 월단위 cron | `0 0 0 1 * *`(매월 1일 00:00) — 대상월 = 전월 1일 |
| 전송 base URL | 환경변수 `KOPISREST_BASE_URL`(미설정 시 개발서버 `http://180.210.79.29:9999`) |
| 전송 청크 크기 | 1000건, `sort_key` 오름차순(TICKET_LIST=`orderId`, DAILY_SUM/MONTHLY_SUM=`TicketDate.id`) |
| accessKey/기관코드 | 환경변수 `KOPISREST_ACCESS_KEY`/`KOPISREST_BSNM_CODE`/`KOPISREST_BSNM_NAME`(미발급 상태라 기본값 공백) |

## 1. 일단위 배치 — ticketList + dailySum

진입점: `KopisSendScheduler.runKopisDailyJob()`

```
KopisSendScheduler.runKopisDailyJob()   [cron "0 0 0 * * *"]
        │
        ▼
kopisDailyJob
  └─ KopisDailyBatchConfig.kopisDailyJobListener().beforeJob()
       └─ targetDate = 어제 (JobExecutionContext 1회 계산 — 재시작 시 최초 값 유지)
        │
        ▼
┌─ ticketExtractManagerStep ──────────────────────────────────────────────┐
│ KopisIdRangePartitioner(getOrderIdRange(targetDate))  [4-way, order_id 범위]│
│   Worker×4 → JdbcPagingItemReader                                         │
│     WHERE (paid_at|cancel_at ∈ [targetDate, +1일))                        │
│       AND 전송 on 공연(§개요) AND NOT EXISTS(이미 스테이징된 주문)         │
│     → KopisTicketExtractItemProcessor.process(orderId)                    │
│          → KopisTicketExtractionService.stage(orderId, targetDate)        │
│               ├─ resolveEventTypes: paidAt/cancelAt 독립 OR 판정("1"/"2")  │
│               └─ buildItems: originalCount 기준 1매씩 분할, 금액 배분(아래 표)│
│   청크 100건=트랜잭션 1개 — skip 없음, 실패 시 retry 3회(지수 백오프)·     │
│   소진 시 Step 실패 → 재시작(NOT EXISTS 필터로 복구, 중복 INSERT 방지는   │
│   추가로 (gubun,target_date,ticket_innb,event_type) 유니크 제약)          │
└───────────────────────────────────────────────────────────────────────────┘
        │
        ▼
ticketListSendStep   [Tasklet, 트랜잭션 1개=청크 1개, 남으면 CONTINUABLE]
  └─ KopisSendService.sendTicketListChunk(targetDate)
       ├─ 대상 0건 / 전부 SENT → 호출 생략
       └─ PENDING sortKey↑ 1000건 → KopisrestClient.sendTicketList()   [POST]
            ├─ 성공(§응답코드) → markSent + KopisTransmissionLog(SUCCESS) — 청크 트랜잭션과 함께 커밋
            └─ 실패 → recordFailure(REQUIRES_NEW, FAIL 독립 커밋) + 예외 → 청크 롤백 → Step 실패
        │
        ▼
┌─ dailySumExtractManagerStep ────────────────────────────────────────────┐
│ KopisIdRangePartitioner(getPerformanceIdRange())  [4-way, performance_id 범위]│
│   Worker×4 → KopisSummaryExtractTasklet.execute()                         │
│     └─ KopisSummaryExtractionService.stageAggregates(DAILY_SUM, targetDate)│
│          ├─ 파티션 범위에 이미 스테이징된 행 있음 → 추출 건너뜀(재실행 중복 방지)│
│          └─ KopisOrderQueryRepository.getAggregates()                     │
│               (order 자신의 performance_id/ticket_date_id/enableDate 스냅샷 기준,│
│                삭제된 공연도 포함 — ticketList와 같은 대상이어야 함)       │
└───────────────────────────────────────────────────────────────────────────┘
        │
        ▼
dailySumSendStep
  └─ KopisSendService.sendDailySumListChunk(targetDate)
       ├─ 0건 → 더미 1건 선삽입(ensureAtLeastDummy), 헤더 totCnt/fromCnt/toCnt = 0/0/0
       └─ ticketList와 동일한 청크 단위로 → KopisrestClient.sendDailySumList()
```

| `buildItems`의 티켓 1장당 `amount` 배분(`hasPaidAmountPerLog`) | 조건 |
|---|---|
| 행(`TicketPurChaseLog`)별 배분 | 모든 행에 `discountAmount` 기록이 있고 그 합이 `order.getOriginalPaidAmount()`와 일치 — 행의 결제액(`resolvePaidAmount()`)을 그 행의 매수로 나누고 행의 마지막 장이 나머지를 흡수 |
| 정가(unitPrice) 비례 배분 | 위 조건을 못 만족하는 과거 주문(행별 할인 기록 없음) — 주문 전체 결제액을 정가 비례로 내림 계산, 전체 마지막 장이 반올림 잔액 흡수 |
| `dscntKndNm`(할인명) | 할인 적용(`discountPerTicket>0`)이면 그 행의 `appliedDiscountName`(없으면 "미적용"), 아니면 항상 "미적용" — `orders.applied_discount_name` 폐지로 주문 단위 폴백 없음(§TICKET_PURCHASE_FLOW_DEV.md §1-a) |

어느 쪽이든 티켓 전체 금액 합계는 `order.getOriginalPaidAmount()`와 정확히 일치한다(취소결제금액=예매금액 운영정책).

**응답코드 처리(`KopisrestClient`)**

| statusCode | 처리 |
|---|---|
| `0000` | 성공 |
| `1020`("이미 전송완료된 데이터") | 멱등 성공으로 흡수 — SENT 커밋 전 끊겨 재시작 때 같은 청크가 다시 나간 경우 |
| `1012`("이미 존재하는 전문") | 멱등 성공으로 흡수(내용이 다르면 KOPIS가 `1013`을 따로 줌 — 그건 실패로 남음) |
| 그 외 | `KopisrestApiException` → 실패로 처리 |

**관련 컴포넌트**
- `KopisDailyBatchConfig` — `kopisDailyJob`의 Step 4개 구성, 재시작 시 `targetDate` 고정
- `KopisIdRangePartitioner` — `[minId, maxId]`를 4등분하는 범용 Partitioner(대상 없으면 빈 파티션)
- `KopisTicketExtractionService.buildItems` — `ticketInnb=orderId+"-"+순번` 채번, 예매/취소 호출 모두 같은 순서라 양쪽 `ticketInnb`가 일치
- `KopisOrderQueryRepositoryImpl.sendTargetPerformance` — Reader SQL과 동일한 전송 대상 공연 조건(§개요)
- `KopisSendService` — `send*Chunk` 1회 호출=청크 1개 전송, 재시작 시 SENT 수를 다시 세어 `fromCnt` 이어서 계산

## 2. 월단위 배치 — monthlySum

진입점: `KopisSendScheduler.runKopisMonthlyJob()` (추출·전송 컴포넌트는 §1과 공유)

```
KopisSendScheduler.runKopisMonthlyJob()   [cron "0 0 0 1 * *"]
        │
        ▼
kopisMonthlyJob
  └─ KopisMonthlyBatchConfig.kopisMonthlyJobListener().beforeJob()
       └─ targetMonth = 전월 1일 (JobExecutionContext 1회 계산 — 재시작 시 최초 값 유지)
        │
        ▼
┌─ monthlySumExtractManagerStep ──────────────────────────────────────────┐
│ KopisIdRangePartitioner(getPerformanceIdRange())  [4-way, performance_id 범위]│
│   Worker×4 → KopisSummaryExtractTasklet                                   │
│     └─ KopisSummaryExtractionService.stageAggregates(MONTHLY_SUM,         │
│          targetMonth, 전월 1일~말일) — 같은 달 재실행 시 이미 스테이징된    │
│          파티션은 건너뜀                                                  │
└───────────────────────────────────────────────────────────────────────────┘
        │
        ▼
monthlySumSendStep
  └─ KopisSendService.sendMonthlySumListChunk(targetMonth)
       ├─ 0건 → 더미 1건 선삽입(dailySum과 같은 플레이스홀더)
       └─ sendDailySumListChunk와 같은 청크 전송 → KopisrestClient.sendMonthlySumList()
```

| 항목 | 일단위(dailySum) | 월단위(monthlySum) |
|---|---|---|
| 0건일 때 헤더(totCnt/fromCnt/toCnt) | `0/0/0`(더미 행은 세지 않음) | `1/1/1`(더미 행을 그대로 셈) |
| 이유 | PDF 3.6 지침 | 헤더 0+더미 1건→`1015`, 헤더 0+빈 목록→`1002`로 거절되어 택함. 개발 서버에서 이 형식이 받아지는지 확인 중 |

**관련 컴포넌트**
- `KopisMonthlyBatchConfig` — `kopisMonthlyJob`의 Step 2개 구성(§1 Tasklet·Service 재사용)

## 3. 기동 시 1회 실행 (임시)

진입점: `KopisSendOnceRunner.run(args)` — `dev` 프로파일 + `KOPISREST_SCHEDULE_ENABLED` 조건(§개요)에서만 등록. 확인이 끝나면 삭제 예정인 일회성 코드(클래스 주석).

```
KopisSendOnceRunner.run(ApplicationArguments args)
        │  (기동을 막지 않도록 가상 스레드에서 실행)
        ▼
kopisDailyJob 실행(runId=기동 시각)
        │
        ▼
kopisMonthlyJob 실행(runId=기동 시각)
```

| 결정 | 내용 |
|---|---|
| 재기동마다 재실행 | 이미 SENT인 스테이징 항목은 다시 보내지 않고, 집계는 이미 스테이징된 파티션을 건너뛰므로 중복 전송 없음 |

## 데이터 모델

### kopis_outbound_item

| 컬럼 | 설명 |
|---|---|
| `gubun` | `TICKET_LIST`(01) / `DAILY_SUM`(02) / `MONTHLY_SUM`(04) |
| `target_date` | 대상 영업일(월단위는 대상월 1일) |
| `sort_key` | 전송 순서 기준 — TICKET_LIST=`Order.orderId`, 집계=`TicketDate.id`. 더미 행은 `0` |
| `payload` | item 1건의 JSON 직렬화(TEXT — jsonb 바인딩 이슈 회피) |
| `ticket_innb` / `event_type` | TICKET_LIST 행에만 채워짐("1"예매/"2"취소). `(gubun, target_date, ticket_innb, event_type)` 유니크 제약(changelog 103) |
| `status` | `PENDING` / `SENT` |

### kopis_transmission_log

| 컬럼 | 설명 |
|---|---|
| `gubun` | `TICKET_LIST` / `DAILY_SUM` / `MONTHLY_SUM` |
| `target_date` | 대상 영업일(월단위는 대상월 1일) |
| `from_cnt` / `to_cnt` | 청크 분할전송 구간 |
| `status` | `SUCCESS` / `FAIL` |
| `status_code` / `status_msg` | kopisrest 응답 코드/메시지 |
| `attempt_at` | 전송 시도 시각 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `kopisrest/batch/KopisSendScheduler.java` | 일/월 배치 cron 트리거(`app`) |
| `kopisrest/batch/KopisSendOnceRunner.java` | 기동 시 1회 실행(`app`, 임시·`dev` 프로파일 전용, §3) |
| `kopisrest/batch/KopisDailyBatchConfig.java` | 일단위 Job/Step 4개 구성(`app`) |
| `kopisrest/batch/KopisMonthlyBatchConfig.java` | 월단위 Job/Step 2개 구성(`app`) |
| `kopisrest/batch/KopisIdRangePartitioner.java` | ID 범위 4등분 Partitioner(`app`) |
| `kopisrest/batch/KopisTicketExtractItemProcessor.java` | ticketList 추출 Processor(`app`) |
| `kopisrest/batch/KopisSummaryExtractTasklet.java` | 집계 추출 Worker Tasklet(`app`) |
| `kopisrest/service/KopisTicketExtractionService.java` | 주문 1건 → ticketList 항목 스테이징(`domain`) |
| `kopisrest/service/KopisSummaryExtractionService.java` | 집계 → dailySum/monthlySum 스테이징(`domain`) |
| `kopisrest/service/KopisSendService.java` | 스테이징 데이터 청크 전송·전송 이력 기록(`infra`) |
| `kopisrest/mapper/KopisTicketItemMapper.java` | `Order`+`TicketPurChaseLog` → `TicketListItem` 매핑(`domain`) |
| `kopisrest/mapper/KopisSummaryItemMapper.java` | `OrderAggregateRow` → `SummaryItem`/더미 매핑(`domain`) |
| `kopisrest/client/KopisrestClient.java` | kopisrest HTTP POST, 응답코드 분기(`infra`) |
| `kopisrest/client/KopisrestApiException.java` | 전송 실패 예외(`infra`) |
| `kopisrest/config/KopisrestConfig.java` | `KopisrestClient` Bean, base URL(`infra`) |
| `kopisrest/config/KopisrestProperties.java` | accessKey/기관코드 설정값(`infra`) |
| `kopisrest/repository/KopisOrderQueryRepository.java`, `KopisOrderQueryRepositoryImpl.java` | Order/Performance QueryDSL 조회(ID 범위, 집계, 전송 대상 판정)(`domain`) |
| `kopisrest/repository/KopisOutboundItemRepository.java` | 스테이징 테이블 JPA 리포지토리(`domain`) |
| `kopisrest/repository/KopisTransmissionLogRepository.java` | 전송 이력 JPA 리포지토리(`domain`) |
| `kopisrest/port/KopisPort.java`, `kopisrest/adapter/KopisPersistenceAdapter.java` | out port·구현(`domain`) |
| `kopisrest/entity/KopisOutboundItem.java`, `KopisOutboundGubun.java`, `KopisOutboundItemStatus.java` | 스테이징 엔티티·구분·상태(`domain`) |
| `kopisrest/entity/KopisTransmissionLog.java`, `KopisTransmissionStatus.java` | 전송 이력 엔티티·상태(`domain`) |
| `kopisrest/dto/IdRange.java`, `OrderAggregateRow.java`, `TicketListItem.java`, `SummaryItem.java`, `KopisrestRequest.java`, `KopisrestMonthlyRequest.java`, `KopisrestResponse.java` | 파티션 범위·집계 행·요청/응답 envelope DTO(`domain`) |
| `performance/service/PerformanceUpdateService.java` (`validateKopisSendToggle`/`validateKopisExtraInfoLock`) | 전송 여부·부가 정보 변경 잠금(`domain`) |
| `payment/repository/OrderRepository.java` (`existsByPerformance_IdAndPaidAtIsNotNull`) | 판매 이력 존재 확인(전송 여부 잠금용)(`domain`) |
| `db/changelog/changes/101-add-kopis-outbound-tables.sql` | `kopis_outbound_item`/`kopis_transmission_log` 테이블 생성 |
| `db/changelog/changes/103-kopis-outbound-item-ticket-innb.sql` | `ticket_innb`/`event_type` 컬럼·유니크 제약 추가 |

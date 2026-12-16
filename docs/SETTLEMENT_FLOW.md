# 정산(Settlement) 자동 배치 흐름

> 파일 위치: `docs/SETTLEMENT_FLOW.md`
> 관련 문서: [`docs/INQUIRY_STATUS_FSM.md`](INQUIRY_STATUS_FSM.md), [`docs/OUTBOX_CDC_FLOW_DEV.md`](OUTBOX_CDC_FLOW_DEV.md)
> 설계 배경(왜 파티셔닝했는지, 정산 INSERT에 별도 트랜잭션을 두지 않는 이유, GRID_SIZE/청크 크기 근거)은 문서가 아니라
> `SettlementBatchConfig`/`SettlementCreationService`/`SettlementJdbcRepository`/`ThreadConfig.batchPartitionThread`의
> 클래스·메서드 주석 참고.

정산은 창작자가 건별로 요청하는 방식이 아니라, 배치가 매일 자정 `Settlement` row를 만든다. 실제 PG(이니시스 지급요청) 이체는 자동으로 트리거되지 않고, 관리자가
정산 상세 화면에서 건별로 수동 트리거한다("관리자 정산 커서 목록/상세 조회 + PG사 정산요청 버튼"
절 참고).

- 일반 공연·오픈런 구분 없이 **회차 일시가 지나면**(`ticket_date.enable_date` 경과) 그 회차를 정산한다. 시즌 종료를
  기다리지 않는다. KOPIS 연동 공연의 회차는 대상이 아니고, 공연이 삭제(창작자 삭제·회원 탈퇴)됐어도 팔린 회차는 정산한다.
- 대상 선택은 회차 테이블만 본다 — 지났고 `ticket_date.settled_at`이 비어 있는 회차. 정산을 마치면 `settled_at`을 채워 다시 고르지 않는다.
- 정산 row는 회차 주문을 `(performance_id, ticket_date_id)`로 그룹 집계해 회차마다 한 건씩 만든다. 같은 공연에 같은
  일시 회차가 여러 개여도 회차마다 따로 정산한다. `settlement.enable_date`는 회차 일시의 표시용 스냅샷이다.

---

## 배치 실행 흐름

다른 배치들과 마찬가지로(CLAUDE.md "배치 잡 전반" 참고) 단일 tasklet이 아니라 파티셔닝된
Manager/Worker Step 구조다 — 공연 하나에서 실패가 나도 배치 전체가 막히지 않는다.

```
SettlementScheduler (@Scheduled cron="0 0 0 * * *", 매일 자정)
  └─ referenceDateTime = LocalDateTime.now()를 job parameter로 고정해 넘김
  └─ settlementGenerationJob
       └─ settlementManagerStep   (매일 실행)
            ├─ Partitioner: 정산 대상 회차(ticket_date) id min/max 범위를 4-way 파티션
            │     (MinMaxIdPartitioner, WHERE: ticket_date.settled_at IS NULL,
            │      ticket_date.enable_date <= referenceDateTime, 공연 kopis_id IS NULL — 공연·회차 삭제 여부는 보지 않음)
            └─ Worker Step (청크 50개 회차, faultTolerant, skipLimit=10, skip(Exception.class))
                 ├─ Reader    — 파티션 구간 내 정산 대상 회차 id를 50개씩 페이징 조회 (Processor 없음)
                 ├─ Writer(SettlementChunkWriter) — 청크의 회차 id 전체를
                 │     SettlementCreationService.settleRounds(ticketDateIds, referenceDateTime)
                 │     ├─ OrderPort.getSettlementCandidatesForTicketDates(회차 id) — (performance_id, ticket_date_id) 그룹 집계
                 │     ├─ createSettlementsForCandidates(정산일 계산·창작자 id 일괄 매핑
                 │     │     → SettlementJdbcRepository.bulkInsert, 청크 트랜잭션에 합류)
                 │     └─ TicketDatePort.markSettled(회차 id 전체, referenceDateTime) — 판매 없는 회차도 표시
                 └─ 실패 시 SettlementSkipListener(AbstractIdSkipListener 구현)가 회차 id로 로그 + Sentry
                       전송을 남기고 skipLimit(10)까지는 해당 회차만 건너뜀

지급요청은 정산 생성 시 자동 발행되지 않는다 — 관리자 수동 트리거(아래 "관리자 정산 조회/PG 정산요청" 절의
POST /admin/settlement/{id}/transfer-request)가 PROCESSING 전이와 함께 SETTLEMENT_TRANSFER outbox를 적재한다.
```

**관련 컴포넌트**
- `SettlementScheduler` — 매일 자정 Job을 트리거하고 기준 시각을 job parameter로 고정 전달
- `SettlementChunkWriter` — 청크(최대 50개 회차) 단위로 `SettlementCreationService.settleRounds`를 호출하는 Writer
- `SettlementCreationService` — 회차 집계·정산일 계산·창작자 id 매핑 후 벌크 INSERT, 회차 정산 완료 표시를 오케스트레이션
- `SettlementJdbcRepository.bulkInsert` — 청크의 정산 row를 다중 VALUES INSERT 한 번으로 적재
- `SettlementTransferService` — 관리자 지급요청 접수·outbox 소비(이니시스 지급요청)

### 정산 생성일 vs 정산 예정일 — 서로 다른 개념

- **정산 생성일**: 회차가 지난 뒤 처음 도는 자정 배치 시각.
- **`settlementDate`**(`Settlement.settlementDate`): 실제 이체 예정일. 해당 회차 일자 다음 날부터 **영업일 7일째**로
  계산(`SettlementDateCalculator.calculateSettlementDate`).
- **정산 금액**: 총 판매금액(할인 적용 후 성공 결제금액 합계) - 수수료. 수수료 = 총 판매금액 ×
  `settlement.fee-rate`(기본 6.5%, 원 미만 절사) — 정산 row 생성 시점의 비율이 `settlement.fee_rate`에
  스냅샷된다(`SettlementMemo.calculate`).

영업일 판정(`KoreanBusinessDayChecker.isBusinessDay`)은 주말(코드 직접 판정) + 노동절(5/1, 하드코딩
— 공공데이터포털 API가 관공서 공휴일 기준이라 노동절을 포함하지 않기 때문) + 그 외 공휴일
(`PublicHolidayCalendar`, DB 적재 공휴일 + L1 캐시)을 확인한다. 적재/조회 흐름은
`docs/HOLIDAY_FLOW.md` 참고.

---

## 대상 후보 조회 — 회차 단위 order 그룹 집계

`OrderAdvanceRepositoryImpl.getSettlementCandidatesForTicketDates(ticketDateIds)`는 청크 회차들의 SUCCESS·CANCEL
`orders`를 `(performance_id, ticket_date_id)`로 그룹 집계해 `SettlementOrderAggDto` 리스트를 반환한다. 회차 일시는 주문
스냅샷이 아니라 회차의 현재 값을 쓴다. 이미 정산된 회차를 따로 빼지 않는다 — 정산 row 생성과 `settled_at` 표시가 같은 청크
트랜잭션이라 정산 row가 있는 회차는 Reader 단계에서 이미 빠진다. 동시 실행 같은 예외 상황의 중복은
`uq_settlement_performance_ticket_date`(`performance_id`, `ticket_date_id`) 유니크 인덱스가 막는다.

## 저장 — 청크 단위 벌크 INSERT

```
┌─ Spring Batch 청크 트랜잭션 (SettlementBatchConfig — chunk(CHUNK_SIZE, transactionManager)) ─┐
│ SettlementChunkWriter.write(chunk)                                                            │
│        │                                                                                      │
│        ▼                                                                                      │
│ SettlementCreationService.settleRounds(ticketDateIds, referenceDateTime)                      │
│   └─ OrderPort.getSettlementCandidatesForTicketDates → createSettlementsForCandidates         │
│        │                                                                                      │
│        ▼                                                                                      │
│ SettlementDateCalculator.calculateSettlementDate(회차 일자)                                   │
│   └─ KoreanBusinessDayChecker → HolidayApiClient.isHoliday  (월 단위 메모리 캐시)             │
│        │                                                                                      │
│        ▼                                                                                      │
│ PerformanceRepository.findCreatorIdsByIdIn(performanceIds)   ← 창작자 id 일괄 매핑            │
│   └─ 매핑 없는 공연 → 로그 후 해당 후보 건너뜀                                                │
│        │                                                                                      │
│        ▼                                                                                      │
│ 후보 → SettlementBulkInsertRow 변환(Hibernate 엔티티 생성 없음)                               │
│        │                                                                                      │
│        ▼                                                                                      │
│ SettlementJdbcRepository.bulkInsert(rows)                                                     │
│   INSERT INTO settlement ... VALUES (...),(...),... RETURNING id                              │
│        │                                                                                      │
│        ▼                                                                                      │
│ TicketDatePort.markSettled(회차 id, referenceDateTime)  ← ticket_date.settled_at 채움         │
└───────────────────────────────────────────────────────────────────────────────────────────────┘
        │
        ├─ 청크 커밋 → 정산 row 확정
        └─ Writer 예외 → 청크 롤백(INSERT 포함) → faultTolerant 스캔으로 회차 단건씩 재작성,
                          실패 회차는 SettlementSkipListener가 skip 처리
```

**관련 컴포넌트**
- `SettlementDateCalculator` — 회차 일자 다음 날부터 영업일 7일째를 정산 예정일로 계산
- `SettlementMemo.calculate` — 총 판매금액 × 수수료율(6.5%)로 수수료를 계산하고 정산 금액을 확정
- `PerformanceRepository.findCreatorIdsByIdIn` — 공연 id 목록을 창작자 id로 일괄 매핑
- `SettlementJdbcRepository.bulkInsert` — 다중 VALUES `INSERT ... RETURNING id`로 정산 row 일괄 적재

---

## 창작자용 정산 내역 조회

`GET /creator/settlement/{performanceId}/{ticketDateId}` (`CreatorController.getSettlements` →
`CreatorService.getSettlements`)

```
GET /creator/settlement/{performanceId}/{ticketDateId}
        │
        ▼  [@IsWriter — performanceId 기준 소유권 검증]
SettlementAdvanceRepository.getSettlementForRound(performanceId, ticketDateId)
  (settlement.ticket_date_id로 직접 조회 — 회차 일시로 변환하지 않음)
  └─ 해당 회차에 정산 없음 → 본문 없는 200(404 아님)
```

**관련 컴포넌트**
- `CreatorService.getSettlements` — 회차 하나의 정산 내역을 단건 조회하는 진입점
- `SettlementAdvanceRepository` — 창작자용 단건 조회 전담(소유권 검증은 `@IsWriter`에 위임, creator id로 별도 필터링하지 않음)

### 창작자용 정산 전체 목록 조회

`GET /creator/settlement/list/{cursorId}` (`CreatorController.getSettlementList` →
`CreatorService.getSettlementListForCreator`) — 공연+회차 하나로 좁히지 않고 로그인한 창작자의
전체 정산 내역을 커서 기반으로 조회한다.

```
GET /creator/settlement/list/{cursorId}?performanceId=&status=
        │
        ▼
SettlementAdvanceRepository.getListForCreator(creatorId, cursorId, performanceId?, status?)
  id 내림차순 커서(관리자용 SettlementAdminRepository.getList와 동일 골격) +
  settlement.creator.id.eq(creatorId)를 첫 조건으로 강제, performanceId/status는 선택 필터
        │
        ▼
CreatorSettlementListResponse { items: CreatorSettlementListDto[], hasNext }
```

`CreatorSettlementListDto`는 관리자용 `SettlementListDto`(creatorId/creatorNickName 포함)를
재사용하지 않고 별도 타입이다 — 이 화면은 항상 로그인한 창작자 본인 것만 보여주므로 그 필드는
불필요한 대신, `SettlementItemDto`(단건 조회)처럼 실제 금액(총 판매금액/수수료/최종금액)과
`posterUrl`/`status`를 담아 목록만으로 얼마씩 정산받는지 바로 확인할 수 있게 한다.
`roundDateTime`(정산 대상 회차의 관람일)과 `settlementCreatedAt`(이 정산 row가 생성된 시각 —
예매일도 관람일도 아님) 두 필드는 이름이 헷갈리기 쉬워 각각 Schema 설명으로 구분해 뒀다.

**관련 컴포넌트**
- `CreatorService.getSettlementListForCreator` — 창작자 전체 정산 목록 조회 진입점
- `CreatorSettlementListDto` — 목록 전용 DTO(관리자용과 분리, `posterUrl`/`status` 포함)

---

## KG이니시스 연동 — 지급요청 등록

원래 이 경로는 PortOne `TransferClient#createPlatformManualTransfer`(수기 정산건 생성)로
구현돼 있었으나, PortOne "정산자동화 서비스" 신청 자체가 막혀 있어 실제로 쓸 수 없었다 — KG이니시스
AML "지급요청"(`POST /rest/api/openmall/payreq`) 호출로 완전히 교체됐다. outbox 소비측
`SettlementTransferService.processTransfer`가 `PlatformTransferClientService.requestPayout`을 호출하고, 실제 HTTP
요청 구성은 `IniPayReqClient`가 맡는다. 송금결과 조회(`payresult`)로 이체 완료를 확정하는 단계는 두지 않는다 —
REQUESTED(접수됨)·FAILED(거절·통신 오류, 확인요망)가 이 시스템이 자동으로 추적하는 마지막 상태이고, 둘 사이의
불일치는 관리자가 이니시스 송금결과와 대조해 결과 정정 API로 바로잡는다(아래 "관리자 결과 정정" 참고).

| 이니시스 지급요청 필드 | 값 |
|---|---|
| `idMall` | 창작자의 `member.id`(문자열) — `PlatformPartnerClientService`가 파트너 "정보등록" 때 쓴 값과 동일 |
| `dtPay` | `Settlement.payDate`(`yyyyMMdd`) — 정산예정일, 이미 지났으면 내일 이후 첫 영업일(`SettlementDateCalculator.resolvePayDate`) |
| `amtSupply` | `Settlement.settlementAmount` |
| `clService` | 차수구분, 현재 `"0"`(익일지급) 고정 |
| `svcDmlCd` | `"INS"`(등록) 고정 — 취소/삭제(`"DEL"`)는 아직 미구현 |
| `svcType` | `"REQ"`(지급) |
| `X-Request-ID` | 이니시스 형식 `UUID-KST yyyyMMddHHmmssSSS`(54byte, `IniRequestId`) — 아니면 EH03으로 거절된다. 지급요청 시작 때 새로 만들어 `transfer_id`에 저장하고, MQ 재시도·재실행은 저장된 같은 값을 써서 이니시스가 중복 접수(EH06)로 막는다. EH06은 "이미 접수됨"으로 보고 REQUESTED로 둔다. 이니시스가 거절해 초기화되면 `transfer_id`를 비우고 차수가 올라, 다음 지급요청은 새 값으로 나간다 |

실패 분류·서킷브레이커(`PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER`, 이름은 그대로 재사용)는
결제 쪽(`PaymentClientService`)과 동일한 패턴이다.

파트너(정산 대상) 등록 절차도 같은 이유로 PortOne → KG이니시스 AML "정보등록" API로 교체됐다 —
창작자가 본인인증(`MemberService.checkAuth`)으로 생년월일을 확보한 뒤 `BusinessAuthController`/
`BusinessAuthService`로 계좌 인증을 제출하면, 계좌 실소유주 확인(KG이니시스 계좌인증서비스
acctchk)만 거쳐 이니시스에 원천징수 비대상자(NonWhtPayer) 파트너로 등록된다
(`PlatformPartnerClientService`).

> 계좌 인증 엔드포인트(`BusinessAuthController`)는 아직 `IniServiceAvailabilityGuard`(KG이니시스 임시 비활성화,
> 503)로 막혀 있다. 정보등록·지급요청 서비스는 가드 없이 호출되지만, 계좌 인증이 막혀 신규 창작자는 정보등록에
> 도달하지 못하고, 이니시스는 정보등록된 서브몰에만 지급하므로 그런 창작자의 지급요청은 거절(→ PENDING, 차수+1)될 수
> 있다 — `BUSINESS_AUTH_ACCOUNT_VERIFICATION_DEV.md` 참고.

### 탈퇴한 창작자의 정산 — 기존 지급요청 그대로, 이니시스 파트너는 수동 삭제

```
창작자 탈퇴 (ENTITY_DELETE_CASCADE.md §1)
  │   판매 중인 공연·관람일이 남은 예매가 있으면 탈퇴 불가 → 탈퇴 시점엔 정산 대상 회차가 전부 끝난 상태
  │
  ├─ settlement 행        → 보존(member FK 없음, member_id 값만 남음) — 관리자 목록/상세 조회 가능
  ├─ 공연                 → 삭제 표시(closeForWithdrawal) — 정산 생성 배치가 삭제된 공연을 빼므로
  │                          아직 안 만들어진 정산은 누락(PLAN_WITHDRAWN_CREATOR_SETTLEMENT.md)
  ├─ 이니시스 파트너      → 삭제(DEL)하지 않음. PlatformPartnerClientService.markPartnerWithdrawn()이
  │                          같은 정보로 UPD 재등록하면서 상호명 앞에 "[탈퇴회원] "을 붙인다
  └─ member/business_auth → MQ 후처리 마지막에 하드 삭제
        │
        ▼
관리자 정산 상세  GET /admin/settlement/{id}  → creatorWithdrawn=true
        │
        ▼
POST /admin/settlement/{id}/transfer-request   ← 탈퇴 전과 같은 지급요청(idMall = 회원 id)
        │
        ▼
남은 정산 지급이 끝나면 관리자가 이니시스 관리자 화면에서 "[탈퇴회원]" 파트너를 직접 삭제
```

- `PlatformPartnerClientService.markPartnerWithdrawn` — 탈퇴 표시 UPD 재등록(상호명 50바이트 한도 안으로 자름)
- `MemberFallback.isWithdrawn` — 정산 상세의 `creatorWithdrawn` 계산(member row 없음 또는 DELETED)

---

## 관리자 정산 커서 목록/상세 조회 + PG사 정산요청 버튼

```
GET /admin/settlement/list  { cursorId, createDate?, keyword? }
        │
        ▼
SettlementAdminRepository — id 내림차순 커서 페이지네이션(ReportAdvanceRepository와 동일 방식)
  createDate(생성일 단위 일치)·keyword(정산 대상 회원 닉네임·이메일 부분 일치) 필터링
        │
        ▼
SettlementListResponse { items: SettlementListDto[](정산 id, 공연 id/제목, 창작자 id/닉네임, 생성일시), hasNext }


GET /admin/settlement/{id}
        │
        ▼
SettlementAdminService.getDetail(id)
  └─ findById(id) → SettlementDetailResponse.from(settlement)
        │
        ▼
SettlementDetailResponse { Settlement + SettlementMemo 전체 필드(총 성공/취소금액, 수수료율, 최종금액, 이니시스 지급요청 참조값 포함) }


① 관리자 지급요청 / 재시도
POST /admin/settlement/{id}/transfer-request (PENDING 전용) 또는 /transfer-retry (FAILED 전용)
        │
        ▼
SettlementTransferService.requestTransfer / retryTransfer(id)
        │
        ▼
┌─ [tx] SettlementTransferResultService.startTransfer / retryTransfer ─────────┐
│ 조회 → 대상 상태(PENDING 또는 FAILED)가 아니면 상태별 문구로 400               │
│ UPDATE ... SET status=PROCESSING, transfer_id, transfer_event_id, pay_date,   │
│               transfer_attempt(+1, 재시도만)                                  │
│        WHERE id=? AND status=? AND transfer_attempt=?                         │
│   └─ 0건(동시 요청에서 짐) → 400, outbox 적재 안 함                            │
│ outbox_event INSERT (SETTLEMENT_TRANSFER {settlementId, requestId})          │
└──────────────────────────────────────────────────────────────────────────────┘
        │  200 + 정산 상세(PROCESSING)
        ▼
② outbox 소비 (OutboxPollingScheduler 30초 폴링 → outboxEventQueue → RabbitMqManager)
SettlementTransferService.processTransfer(settlementId, requestId)
  ├─ 정산이 이 requestId로 PROCESSING이 아님(재전달·이전 차수·관리자 정정 뒤 늦은 메시지) → 스킵
  ▼  (트랜잭션 밖)
POST /rest/api/openmall/payreq
  │  ※ 아래 [tx]는 전부 "WHERE id=? AND transfer_id=<이 requestId> AND status='PROCESSING'" 조건부 UPDATE —
  │    0건이면 다른 쪽이 먼저 바꾼 것이라 덮어쓰지 않는다
  ├─ SB01·SB05 접수 → [tx] REQUESTED (SB05: 고객확인이행 대상이지만 등록 성공)
  ├─ EH06 중복   → [tx] REQUESTED (같은 X-Request-ID가 이미 접수됨)
  ├─ 거절        → SettlementTransferRejectedException → 재시도 없이 DLQ
  └─ 통신 오류   → 예외 → 배치 재시도(2회) → DLQ
        │  위 둘 다 DLQ 소비
        ▼
RabbitMqManager.recordFailedMessage → 헤더(biz-id, event-type)로 이벤트 식별, 없으면 본문 파싱
        │
        ├─ 본문(SettlementTransferEvent)까지 해석됨
        │  ▼
        │  ┌─ [tx] recordDeadLetteredTransfer ──────────────────────────────────┐
        │  │ inbox_event FAILED(markDeadLettered) + 정산 FAILED                  │
        │  │ (markNeedsInicisCheck, 이니시스 확인요망)를 한 트랜잭션으로 커밋      │
        │  │ — 한쪽이 실패하면 둘 다 롤백                                        │
        │  └──────────────────────────────────────────────────────────────────┘
        └─ 본문 해석 실패(헤더로 이벤트 id는 확정됐지만 payload가 깨짐)
           → inbox_event FAILED만 기록("정산 상태 수동 확인 필요") — 정산은 PROCESSING 그대로,
             관리자가 이니시스 송금결과와 직접 대조해야 함

③ 관리자 재시도 — FAILED만, 새 X-Request-ID로 ①을 그대로 반복(POST .../transfer-retry)

④ 관리자 결과 정정 — 이니시스 송금결과와 대조해 어긋난 건을 바로잡음(PATCH /admin/settlement/{id}/transfer-result)
SettlementAdminService.overrideTransferResult(id, request)
        │
        ▼
SettlementTransferService.overrideTransferResult(id, target, reason)
        │
        ▼
┌─ [tx] SettlementTransferResultService.overrideTransferResult ────────────────┐
│ REQUESTED/FAILED로만, PENDING이거나 target과 이미 같으면 400                   │
│ UPDATE ... SET status=target, last_transfer_error=reason WHERE id=? AND       │
│        status=<조회 시점 상태>                                                │
│ transferEventId가 있으면 같은 시도의 inbox도 overrideInboxStatus              │
│   (REQUESTED→DONE, FAILED→FAILED) — inbox가 처리 중이거나 없으면 정산만 바뀜   │
└──────────────────────────────────────────────────────────────────────────────┘
```

> **연동 테스트 경로(임시)**: `settlement.test-endpoint-enabled=true`(환경변수 `SETTLEMENT_TEST_ENDPOINT_ENABLED`)일 때만
> 인증 없이 참고 회원(회원 ID 5 고정) 대상으로 `POST /api/v1/settlement-test/transfer-request?amount=`(테스트 정산을 그 자리에서
> 1건 만들고 ①과 같은 처리 — `SettlementTestSupportService`, 1~100,000원)·`GET /api/v1/settlement-test/{id}`(회원 5번 정산만 조회),
> 참고 회원(회원 ID 5 고정)의 정산 파트너 입점 등록 `POST /api/v1/settlement-test/partner`(계좌인증만 건너뛰고 정보등록 흐름은 그대로 —
> `BusinessAuthService.registerPartnerSkippingAccountVerificationForTest`)·`GET /api/v1/settlement-test/partner`(registrationStatus 조회)가
> 열린다(`SettlementTransferTestController`). 실제 이니시스 지급요청이 나가므로 테스트할 때만 켜고, 연동 테스트가 끝나면 코드에서 지운다.

**관련 컴포넌트**
- `SettlementAdminRepository` — 관리자용 정산 목록/상세 조회 전담(창작자용 `SettlementAdvanceRepository`와 분리)
- `SettlementAdminService.requestPgTransfer`/`retryPgTransfer`/`overrideTransferResult` — 지급요청·재시도·결과 정정 버튼 API(처리 후 상세 반환)
- `SettlementTransferService` — 관리자 지급요청·재시도 접수, outbox 소비(이니시스 지급요청), 결과 정정 위임(트랜잭션 없음)
- `SettlementTransferResultService` — 상태 전이+outbox 적재, 이니시스 호출 앞뒤 상태 변경을 각각 짧은 트랜잭션으로 커밋. 결과 정정은 정산과 같은 시도의 inbox를 한 트랜잭션에서 함께 바꿈
- `SettlementRepository` 조건부 UPDATE(`startTransfer`/`markRequested`/`markTransferFailed`/`overrideTransferResult`) —
  "이 상태(·이 X-Request-ID)일 때만" 바꿔 동시 요청·중복 메시지 중 한 쪽만 반영(0건이면 물러남)
- `Settlement` — 상태별 가드(`assertTransferRequestable`/`assertTransferRetryable`/`assertResultOverridable`), 차수 계산, 처리 대상 판정(저장된 X-Request-ID와 비교)
- `SettlementStatus` — PENDING/PROCESSING/REQUESTED/FAILED 상태 enum, `toInboxStatus()`로 결과 정정 시 inbox 대응 상태 결정
- `SettlementTransferRejectedException` — 이니시스 거절(접수 코드 아님) 전용, 재시도 없이 DLQ로 보내는 신호
- `IniRequestId` — 이니시스 X-Request-ID 생성(정보등록·지급요청 공용)
- `SettlementDateCalculator.resolvePayDate` — 이니시스에 보낼 지급일자 결정
- `PlatformTransferClientService` — 이니시스 응답 code를 접수/중복/거절로 분류
- `OutboxPort.overrideInboxStatus`/`InboxEventRepository.overrideStatus` — 관리자 결과 정정이 같은 시도의 inbox 행을 함께 맞춤
- `InboxEventService` — `SETTLEMENT_TRANSFER` inbox는 조회만 허용, 재실행·확인 처리는 400(`InboxEvent.assertRetryable`/`assertIgnorable`) — 정산 관리의 재시도·결과 정정 API를 쓴다

---

## 구 플로우(창작자 요청 기반) — 완전 삭제됨

이전에는 창작자가 회차 단위로 정산을 직접 요청(`POST /creator/settlement`)하면 관리자가 문의
(`InquiryType.SETTLEMENT`)를 승인/반려하는 방식이었다. 자동 배치 전환 후 커밋 `692cbd5`에서 주석까지
포함해 완전히 삭제됐다(`Settlement` 엔티티 자체도 재설계되어 그대로 복원 불가) — 삭제된 것:
`SettlementService`/`SettlementProcessingService`/`SettlementStatus`(구 REQUESTED/COMPLETED/REJECTED)/
`dto.SettlementCreateRequest·Response`/`CreatorController#requestSettlement`/`InquiryType.SETTLEMENT`와
관련 `InquiryService` 분기 3개. 요청 방식을 다시 도입하려면 이 커밋 이전 이력을 참고해 새로 설계해야 한다.

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `settlement/Settlement.java`, `SettlementStatus.java`, `SettlementMemo.java` | 엔티티/상태 enum/정산 근거 임베더블 |
| `settlement/SettlementDateCalculator.java`, `KoreanBusinessDayChecker.java` (공휴일은 `holiday/` 패키지) | 정산 예정일(영업일 7일) 계산 |
| `settlement/repository/SettlementAdvanceRepository.java` | 창작자용 단건/전체 목록 조회 |
| `settlement/dto/CreatorSettlementListDto.java`, `CreatorSettlementListResponse.java` | 창작자용 전체 목록 조회 DTO |
| `settlement/dto/SettlementOrderAggDto.java`, `SettlementBulkInsertRow.java`, `settlement/repository/SettlementJdbcRepository.java` | 그룹 집계 결과 / 벌크 INSERT |
| `settlement/service/SettlementCreationService.java` | 정산 생성 오케스트레이션(창작자 id 매핑 → 벌크 저장 → outbox 적재) |
| `settlement/repository/SettlementRepository.java` | JPA 리포지토리(`findByIdForTransfer` — 지급요청용 조회, creator는 id만 사용) |
| `settlement/service/SettlementTransferService.java` | 관리자 지급요청·재시도 접수 / outbox 소비 / 결과 정정 위임 |
| `settlement/service/SettlementTransferResultService.java` | 지급요청 앞뒤 상태 변경, 관리자 결과 정정(정산+inbox 한 트랜잭션) |
| `settlement/exception/SettlementTransferRejectedException.java` | 이니시스 거절(접수 코드 아님) 신호 — DLQ로 보내 FAILED로 남김 |
| `config/mq/RabbitMqManager.java` (`recordDeadLetteredOutboxEvent`/`recordDeadLetteredTransfer`) | `SETTLEMENT_TRANSFER` DLQ 도착 시 헤더(biz-id/event-type)로 이벤트 식별, 본문까지 해석되면 inbox FAILED 확정과 정산 FAILED를 한 트랜잭션으로 묶음(본문 해석 실패 시 inbox만 FAILED) |
| `settlement/dto/SettlementTransferResultUpdateRequest.java` | 관리자 결과 정정 요청 DTO(status: REQUESTED/FAILED, reason) |
| `db/changelog/changes/088-add-version-to-settlement.sql` | `settlement.version` 낙관적 락 컬럼 추가(기본값 0) |
| `settlement/batch/SettlementBatchConfig.java`, `SettlementChunkWriter.java`, `SettlementSkipListener.java`, `SettlementScheduler.java` | Spring Batch Job/Step 정의, 회차 id Writer, 스킵 처리, cron 트리거 |
| `db/changelog/changes/122-add-ticket-date-settled-at.sql` | 회차(`ticket_date`) 정산 완료 시각 컬럼 추가·백필 |
| `db/changelog/changes/123-settlement-unique-by-ticket-date.sql` | `settlement.ticket_date_id` 추가, 유니크 키를 `(performance_id, ticket_date_id)`로 교체 |
| `config/batch/MinMaxIdPartitioner.java` | Manager Step이 쓰는 id 범위 파티셔너 |
| `payment/repository/OrderAdvanceRepositoryImpl.java` | 회차 단위 order 그룹 집계 쿼리 |
| `db/changelog/changes/118-settlement-transfer-failed.sql` | `settlement.transfer_event_id` 컬럼 추가 — 결과 정정 시 같은 시도의 inbox 행을 찾는 데 사용 |
| `payment/service/PlatformTransferClientService.java` | 이니시스 AML "지급요청" 필드 매핑 래퍼(옛 PortOne TransferClient 대체) |
| `payment/service/IniPayReqClient.java` | 이니시스 지급요청 실제 HTTP 호출 |
| `event/event/SettlementTransferEvent.java` | 지급요청 outbox payload(정산 id, X-Request-ID) |
| `settlement/repository/SettlementAdminRepository.java`, `settlement/service/SettlementAdminService.java` | 관리자 목록/상세 조회, PG사 정산요청/재시도/결과 정정 |
| `db/changelog/changes/036-settlement-auto-batch.sql` | 구 스키마 → 신 스키마(performance_id/enable_date/memo) 마이그레이션 |
| `db/changelog/changes/073-settlement-inicis-payreq-and-pg-fee.sql` | 이니시스 지급요청 참조값/PG 수수료 컬럼 추가 |
| `db/changelog/changes/111-settlement-transfer-attempt.sql` | 지급요청 차수·지급일자·초기화 사유 컬럼 추가, FAIL → PENDING |
| `db/changelog/changes/110-settlement-single-fee-rate.sql` | 플랫폼·PG 정수 수수료율 두 컬럼을 단일 수수료율 `fee_rate NUMERIC(5,2)`로 교체 |

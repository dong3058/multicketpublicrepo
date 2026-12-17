# 정산(Settlement) 흐름

> 파일 위치: `docs/SETTLEMENT_FLOW.md`
> 관련 코드: `com.yeogong.demo.settlement.*`, `com.yeogong.demo.payment.service.{PlatformTransferClientService,IniPayReqClient}`
> 설계 이유(파티셔닝 근거, GRID_SIZE/청크 크기, 청크 트랜잭션에 INSERT를 합류시키는 이유, X-Request-ID 재사용 이유)는
> 문서가 아니라 `SettlementBatchConfig`/`SettlementCreationService`/`SettlementTransferResultService`/`IniRequestId`의
> 클래스·메서드 주석 참고.
> 이니시스 AML "정보등록"(파트너 등록)·계좌 인증 연동은 `docs/BUSINESS_AUTH_ACCOUNT_VERIFICATION_DEV.md` 참고(중복 서술 없음).
> 영업일 계산은 `docs/HOLIDAY_FLOW.md` 참고.

## 개요

| 항목 | 값 |
|---|---|
| 배치 실행 주기 | 매일 자정(`SettlementScheduler`, cron `0 0 0 * * *`) — **현재 `@Scheduled` 주석 처리**(master 브랜치 병합 전용 조치, 병합 전까지 자동 실행 안 됨) |
| 정산 대상 단위 | 회차(`ticket_date`) — 일반·오픈런 구분 없이, 시즌 종료를 기다리지 않음 |
| 정산 대상 조건 | `ticket_date.settled_at IS NULL` AND `ticket_date.enable_date <= 기준시각` AND 공연 `kopis_id IS NULL` (공연·회차 삭제 여부 무관) |
| 정산 row 생성 단위 | 회차마다 1건, 유니크 `(performance_id, ticket_date_id)` |
| 정산 예정일(`settlementDate`) | 회차 일자 다음 날부터 영업일 7일째 |
| 정산 금액 | 총 판매금액(SUCCESS+CANCEL 주문 `paidAmount` 합) − 수수료(총 판매금액 × `settlement.fee-rate`, 기본 `6.5`, 원 미만 절사) |
| 지급요청 트리거 | 배치가 자동 발행하지 않음 — 관리자 수동(`POST /admin/settlement/{id}/transfer-request`) |
| 지급요청 PG | KG이니시스 AML "지급요청"(`POST /rest/api/openmall/payreq`). 구 PortOne 수기이체 경로는 완전 대체됨 |
| 지급요청 추적 상태 | `PENDING → PROCESSING → REQUESTED｜FAILED` — `REQUESTED`가 자동 추적하는 마지막 상태(송금결과 조회는 건별 불가) |
| 연동 테스트 엔드포인트 | `settlement.test-endpoint-enabled`(기본 `false`)일 때만 등록, 인증 없이 회원 ID 5 고정 대상 |

---

## 1. 배치 — 정산 row 자동 생성

진입점: `SettlementScheduler.run()`(cron `0 0 0 * * *`, 현재 주석 처리)

```
SettlementScheduler.run()
  referenceDateTime = LocalDateTime.now() → job parameter 고정 전달(재실행 시 동일 파라미터로 재현)
        │
        ▼
settlementGenerationJob
        │
        ▼
settlementManagerStep
  ├─ MinMaxIdPartitioner — 정산 대상 ticket_date id 범위를 4-way 파티션
  │     (WHERE: settled_at IS NULL, enable_date <= 기준시각, 공연 kopis_id IS NULL)
  └─ settlementWorkerStep × 4 (병렬, faultTolerant, skipLimit=10, skip(Exception.class))
        ├─ Reader   — 파티션 구간 내 대상 ticket_date id를 50개씩 페이징 조회(Processor 없음)
        ├─ Writer(SettlementChunkWriter)
        │     └─ SettlementCreationService.settleRounds(ticketDateIds, referenceDateTime)   [§2]
        └─ 실패 → SettlementSkipListener가 회차 id 로그+Sentry 남기고 skipLimit까지 해당 회차만 건너뜀
```

| 결정 | 내용 |
|---|---|
| 시즌 상태로 거르지 않는 이유 | 오픈런처럼 시즌이 길면 이미 끝난 회차가 시즌 종료까지 정산이 밀림 — 회차 단위로 판정 |
| 삭제 공연 포함 | 창작자 삭제·회원 탈퇴로 삭제 표시된 공연도 이미 팔린 회차는 정산 대상(§6) |
| 기준 시각 고정 | Step/Reader/Writer 어디서도 `now()`를 직접 호출하지 않고 job parameter로만 받음 — 재시작 시 동일 결과 재현 |

**관련 컴포넌트**
- `SettlementScheduler` — Job 트리거, 기준 시각을 job parameter로 고정 전달
- `MinMaxIdPartitioner` — Manager Step이 쓰는 공용 id 범위 파티셔너
- `SettlementSkipListener` — 회차 id 단위 skip 로그·Sentry 전송

---

## 2. 정산 생성 — 회차 집계 → 벌크 INSERT → 정산 완료 표시

진입점: `SettlementChunkWriter.write(chunk)` (§1 Worker Step Writer)

```
┌─ Spring Batch 청크 트랜잭션(SettlementBatchConfig — chunk(50, transactionManager)) ──────────┐
│ SettlementCreationService.settleRounds(ticketDateIds, referenceDateTime)                      │
│        │                                                                                       │
│        ▼                                                                                       │
│ OrderPort.getSettlementCandidatesForTicketDates(ticketDateIds)                                │
│   SUCCESS·CANCEL 주문을 (performance_id, ticket_date_id)로 그룹 집계                           │
│        │                                                                                       │
│        ▼                                                                                       │
│ PerformancePort.findCreatorIdsByIdIn(performanceIds) — 창작자 id 일괄 매핑                     │
│   매핑 없는 공연 → 로그만 남기고 해당 후보 건너뜀                                               │
│        │                                                                                       │
│        ▼                                                                                       │
│ SettlementDateCalculator.calculateSettlementDate(회차 일자)  ─ 같은 날짜는 캐시 재사용          │
│   └─ KoreanBusinessDayChecker(주말+노동절 하드코딩+PublicHolidayCalendar)                      │
│        │                                                                                       │
│        ▼                                                                                       │
│ SettlementMemo.calculate(총판매금액, 총취소금액, feeRate)                                      │
│   수수료 = 총판매금액 × feeRate ÷ 100 (원 미만 절사) / 최종금액 = 총판매금액 − 수수료           │
│        │                                                                                       │
│        ▼                                                                                       │
│ SettlementJdbcRepository.bulkInsert(rows) — 다중 VALUES INSERT...RETURNING id 한 번            │
│        │                                                                                       │
│        ▼                                                                                       │
│ TicketDatePort.markSettled(ticketDateIds, referenceDateTime) ← 판매 없는 회차도 표시           │
└─────────────────────────────────────────────────────────────────────────────────────────────┘
        │
        ├─ 청크 커밋 → 정산 row + settled_at 확정
        └─ Writer 예외 → 청크 롤백(INSERT 포함) → faultTolerant 재처리, 최종 실패는 §1 skip 처리
```

| 결정 | 내용 |
|---|---|
| 별도 트랜잭션 없음 | `SettlementCreationService`/`SettlementJdbcRepository.bulkInsert` 모두 자체 `@Transactional` 없이 청크 트랜잭션에 합류 |
| 중복 방지 | 동시 실행 등 예외 상황은 `uq_settlement_performance_ticket_date` 유니크 인덱스가 막음(정상 흐름은 Reader가 `settled_at` 조건으로 이미 제외) |
| 지급요청 미발행 | 정산 row 생성은 PG 전송을 트리거하지 않음(§5는 관리자 수동 트리거만) |

**관련 컴포넌트**
- `SettlementCreationService.settleRounds`/`createSettlementsForCandidates` — 집계·창작자 매핑·수수료 계산 오케스트레이션
- `OrderAdvanceRepositoryImpl.getSettlementCandidatesForTicketDates` — 회차 단위 주문 그룹 집계
- `SettlementMemo.calculate` — 수수료·최종금액 산출(생성 시점 비율 스냅샷)
- `SettlementJdbcRepository.bulkInsert` — 청크 전체를 한 번의 다중 VALUES INSERT로 적재

---

## 3. 창작자용 정산 조회

진입점: `GET /creator/settlement/{performanceId}/{ticketDateId}`, `GET /creator/settlement/list/{cursorId}`

```
GET /creator/settlement/{performanceId}/{ticketDateId}        GET /creator/settlement/list/{cursorId}?performanceId=&status=
        │                                                              │
        ▼  CreatorService.getSettlements  [@IsWriter(PERFORMANCE)]    ▼  CreatorService.getSettlementListForCreator
회차 존재 확인(TicketDatePort) 실패 → 400                      creator id를 조건에 직접 고정(단일 소유권 경계, @IsWriter 불필요)
        │                                                              │
        ▼                                                              ▼
SettlementAdvanceRepository.getSettlementForRound                SettlementAdvanceRepository.getListForCreator
  (performance_id, ticket_date_id) 직접 조회                        id 내림차순 커서(최대 10+1), performanceId/status는 선택 필터
  정산 없음 → 본문 없는 200(404 아님)                                   │
        │                                                              ▼
        ▼                                                     CreatorSettlementListResponse { items, hasNext }
SettlementItemDto
```

**관련 컴포넌트**
- `CreatorService.getSettlements` — `@IsWriter(ContentType.PERFORMANCE)`로 본인 공연만 조회
- `CreatorService.getSettlementListForCreator` — creator id가 조회 조건 자체라 별도 소유권 검증 없음
- `CreatorSettlementListDto` — 관리자용 `SettlementListDto`와 분리된 목록 전용 DTO(실제 금액·`posterUrl`·`status` 포함)

---

## 4. 관리자용 정산 조회

진입점: `GET /admin/settlement/list`, `GET /admin/settlement/{id}`

```
GET /admin/settlement/list?cursorId=&createDate=&keyword=&status=
        │
        ▼
SettlementAdminRepository.getList — id 내림차순 커서(최대 10+1)
  createDate(생성일 단위 일치) · keyword(정산 대상 회원 닉네임·이메일 부분 일치) · status 필터
        │
        ▼
SettlementListResponse { items: SettlementListDto[], hasNext }


GET /admin/settlement/{id}
        │
        ▼
SettlementAdminService.getDetail → SettlementDetailResponse.from(settlement)
  Settlement + SettlementMemo 전체 필드(총 판매/취소금액·수수료율·최종금액) + creatorWithdrawn(§6)
```

**관련 컴포넌트**
- `SettlementAdminRepository` — 관리자용 목록(전체 창작자 대상), 창작자용 `SettlementAdvanceRepository`와 분리
- `MemberFallback.isWithdrawn` — `SettlementDetailResponse.creatorWithdrawn` 계산(member row 없음 또는 DELETED)

---

## 5. 관리자 지급요청 — PENDING → PROCESSING → REQUESTED｜FAILED

진입점: `POST /admin/settlement/{id}/transfer-request`(PENDING 전용), `/transfer-retry`(FAILED 전용), `PATCH /transfer-result`(결과 정정)

```
① 관리자 지급요청/재시도
POST .../transfer-request 또는 .../transfer-retry
        │
        ▼
SettlementAdminService.requestPgTransfer/retryPgTransfer(id)   ← 메서드 자체엔 트랜잭션 없음(§아래 사유)
        │
        ▼
SettlementTransferService.requestTransfer/retryTransfer
        │
        ▼
┌─ [tx] SettlementTransferResultService.startTransfer/retryTransfer ───────────────┐
│ assertTransferRequestable/Retryable (대상 상태 아니면 400)                        │
│ requestId = IniRequestId.generate() (UUID-KST 타임스탬프, 54byte)                 │
│ outbox 준비(SETTLEMENT_TRANSFER, SettlementTransferEvent)                        │
│ UPDATE ... SET status=PROCESSING, transferId, transferEventId, payDate,          │
│               transferAttempt(+1, 재시도만), version+1                           │
│        WHERE id=? AND status=? AND transferAttempt=?                             │
│   └─ 0건(동시 요청에서 짐) → 400, outbox 적재 안 함                               │
│ outbox_event INSERT                                                              │
└───────────────────────────────────────────────────────────────────────────────────┘
        │  200 + 정산 상세(PROCESSING, 별도 읽기 전용 트랜잭션으로 재조회)
        ▼
② outbox 소비 (CDC → outboxEventQueue → RabbitMqManager, 이벤트마다 개별 처리)
SettlementTransferService.processTransfer(settlementId, requestId)
  ├─ 이 requestId로 PROCESSING 아님(재전달·이전 차수) → 스킵
  ▼ (트랜잭션 밖)
PlatformTransferClientService.requestPayout → IniPayReqClient.payReq  POST /rest/api/openmall/payreq
  ├─ SB01·SB05(접수, SB05=고객확인이행 대상이지만 등록 성공) ─┐
  ├─ EH06(중복 접수, 같은 X-Request-ID 이미 접수됨)         ─┼─▶ [tx] markRequested → REQUESTED
  ├─ 그 외 code(거절) → SettlementTransferRejectedException ─▶ AmqpRejectAndDontRequeueException(재시도 없이 DLQ)
  └─ 통신 오류 → PlatformTransferException               ─▶ 배치 재시도(2회) 후 DLQ
        │
        ▼  (둘 다 DLQ 소비)
RabbitMqManager.recordDeadLetteredTransfer
  헤더(biz-id/event-type)로 이벤트 식별, 실패 시 outbox_event 원본으로 복구
        │
  ┌─ [tx] inbox FAILED(markDeadLettered) + 정산 FAILED(markNeedsInicisCheck) 한 트랜잭션 ─┐
  │   본문 해석까지 실패 → inbox만 FAILED, 정산은 PROCESSING 그대로(관리자 수동 확인)     │
  └──────────────────────────────────────────────────────────────────────────────────────┘

③ 관리자 재시도 — FAILED만, 새 X-Request-ID로 ①을 그대로 반복

④ 관리자 결과 정정 — 이니시스 송금결과와 대조해 어긋난 건을 직접 바로잡음
PATCH .../transfer-result { status: REQUESTED|FAILED, reason }
        │
        ▼
SettlementAdminService.overrideTransferResult → SettlementTransferService.overrideTransferResult
        │
        ▼
┌─ [tx] SettlementTransferResultService.overrideTransferResult ───────────────────┐
│ assertResultOverridable(target)  — PENDING이거나 target과 이미 같으면 400         │
│ UPDATE ... SET status=target WHERE id=? AND status=<조회 시점 상태>              │
│ transferEventId 있으면 같은 시도의 inbox도 overrideInboxStatus                   │
│   (REQUESTED→DONE, FAILED→FAILED) — inbox 없음/처리중이면 정산만 바뀜            │
└────────────────────────────────────────────────────────────────────────────────┘
```

| 결정 | 내용 |
|---|---|
| 실패 시 재시도 안 함 | 통신 오류는 이니시스 접수 여부를 모름 — 같은 요청 자동 재전송은 이중 지급 위험. 재시도 없이 DLQ → FAILED, 관리자가 이니시스 확인 후 재시도/정정 |
| X-Request-ID 재사용 | 같은 시도(`transferId`) 안에서는 MQ 재시도·재실행이 같은 값을 써서 이니시스가 EH06(중복)으로 막음. 관리자 재시도(새 시도)만 새 값 발급 |
| 동시성 보호 | 모든 상태 전이가 "이 상태(·이 X-Request-ID)일 때만" 조건부 UPDATE — 0건이면 다른 요청이 먼저 처리, 그대로 물러남 |
| inbox 재실행 제한 | `SETTLEMENT_TRANSFER` 타입 inbox는 조회만 허용 — 재실행·확인 처리는 400(`InboxEvent.assertRetryable`/`assertIgnorable`), 정산 쪽 재시도·결과 정정 API를 대신 씀 |

**관련 컴포넌트**
- `SettlementAdminService.requestPgTransfer`/`retryPgTransfer`/`overrideTransferResult` — 버튼 API, 처리 후 별도 읽기 전용 트랜잭션으로 상세 재조회(같은 빈 메서드 직접 호출은 프록시를 우회해 `@Transactional` 미적용 + LazyInitializationException 방지)
- `SettlementTransferService` — 지급요청·재시도 접수, outbox 소비, 결과 정정 위임(트랜잭션 없음, 이니시스 HTTP는 트랜잭션 밖)
- `SettlementTransferResultService` — 상태 전이+outbox 적재를 짧은 트랜잭션으로 커밋
- `SettlementRepository` 조건부 UPDATE(`startTransfer`/`markRequested`/`markTransferFailed`/`overrideTransferResult`)
- `Settlement` — 상태별 가드(`assertTransferRequestable`/`assertTransferRetryable`/`assertResultOverridable`), 차수 계산
- `SettlementStatus` — PENDING/PROCESSING/REQUESTED/FAILED, `toInboxStatus()`로 결과 정정 시 inbox 대응 상태 결정
- `PlatformTransferClientService`/`IniPayReqClient` — 이니시스 AML "지급요청" 필드 매핑·실제 HTTP 호출
- `SettlementTransferRejectedException` — 이니시스 거절(접수 코드 아님) 전용, 재시도 없이 DLQ로 보내는 신호
- `IniRequestId` — 이니시스 X-Request-ID 생성(정보등록·지급요청 공용)
- `RabbitMqManager.recordDeadLetteredTransfer` — DLQ 도착 시 inbox FAILED + 정산 FAILED를 한 트랜잭션으로 묶음

---

## 6. 탈퇴한 창작자의 정산

```
창작자 탈퇴(판매 중인 공연·관람일 남은 예매 없어야 가능 → 탈퇴 시점엔 정산 대상 회차가 전부 끝난 상태)
        │
        ├─ settlement 행        → 보존(member FK 없음, member_id 값만 남음) — 관리자 목록/상세 조회 가능
        ├─ 공연                 → 삭제 표시(closeForWithdrawal) — §1 배치는 삭제 여부를 보지 않아 이미 끝난 회차는 그대로 정산
        ├─ 이니시스 파트너      → 삭제(DEL) 안 함. PlatformPartnerClientService.markPartnerWithdrawn()이 같은 정보로
        │                          UPD 재등록하며 상호명 앞에 "[탈퇴회원] " 추가
        └─ member/business_auth → MQ 후처리 마지막에 하드 삭제
        │
        ▼
GET /admin/settlement/{id} → creatorWithdrawn=true
        │
        ▼
POST /admin/settlement/{id}/transfer-request ← 탈퇴 전과 같은 지급요청(idMall = 회원 id, 그대로 유효)
        │
        ▼
지급이 모두 끝나면 관리자가 이니시스 관리자 화면에서 "[탈퇴회원]" 파트너를 직접 삭제
```

**관련 컴포넌트**
- `PlatformPartnerClientService.markPartnerWithdrawn` — 탈퇴 표시 UPD 재등록(상호명 50바이트 한도 안으로 자름)

---

## 데이터 모델 — `settlement`

| 컬럼 | 설명 |
|---|---|
| `performance_id`, `ticket_date_id` | 정산 대상 공연·회차. 유니크 `(performance_id, ticket_date_id)` — 같은 공연·같은 일시 회차가 여럿이어도 회차마다 별도 정산 |
| `enable_date` | 표시용 스냅샷(생성 시점 회차 일시) |
| `member_id`(creator) | FK 없음(`NO_CONSTRAINT`) — 탈퇴로 member 행이 사라져도 정산 행은 남음 |
| `settlement_amount` | 최종 정산금액(= `memo.finalAmount`) |
| `settlement_date` | 정산 예정일(회차일 + 영업일 7일) |
| `total_success_amount`/`total_cancel_amount`/`fee_rate`/`final_amount`(`SettlementMemo` embeddable) | 생성 시점 수수료 산출 근거 스냅샷 — 수수료율이 나중에 바뀌어도 과거 정산은 그대로 |
| `transfer_id` | 이번 시도의 X-Request-ID(컬럼명은 과거 PortOne `transfer_id` 그대로 유지) |
| `transfer_event_id` | 이번 시도의 지급요청 outbox 이벤트 id(결과 정정 시 같은 시도 inbox를 찾는 키) |
| `transfer_attempt` | 지급요청 시도 차수(기본 0, 재시도마다 +1) |
| `pay_date` | 이번 시도에서 이니시스에 보낸 지급일자(dtPay) |
| `last_transfer_error` | 최근 실패 사유(거절·통신오류·관리자 정정 사유), 최대 500자 |
| `status` | `SettlementStatus`(PENDING/PROCESSING/REQUESTED/FAILED), 생성 시 항상 PENDING |
| `version` | 낙관적 락 — 동시 지급요청/정정 충돌 감지, JDBC 벌크 생성 시 기본값 0 |

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `settlement/Settlement.java`, `SettlementStatus.java`, `SettlementMemo.java` | 엔티티/상태 enum/정산 근거 임베더블 |
| `settlement/SettlementDateCalculator.java`, `KoreanBusinessDayChecker.java`(공휴일은 `holiday/` 패키지) | 정산 예정일(영업일 7일) 계산 |
| `settlement/batch/SettlementScheduler.java`, `SettlementBatchConfig.java`, `SettlementChunkWriter.java`, `SettlementSkipListener.java` | 배치 Job/Step 정의, cron 트리거(현재 주석), 청크 Writer, 스킵 처리 |
| `config/batch/MinMaxIdPartitioner.java` | Manager Step 공용 id 범위 파티셔너 |
| `settlement/service/SettlementCreationService.java` | 집계·창작자 id 매핑·수수료 계산·벌크 저장 오케스트레이션(§2) |
| `settlement/dto/SettlementOrderAggDto.java`, `SettlementBulkInsertRow.java`, `settlement/repository/SettlementJdbcRepository.java` | 그룹 집계 결과 / 벌크 INSERT |
| `payment/repository/OrderAdvanceRepositoryImpl.java`(`getSettlementCandidatesForTicketDates`) | 회차 단위 order 그룹 집계 쿼리 |
| `settlement/port/SettlementPort.java`, `settlement/adapter/SettlementPersistenceAdapter.java` | out port·구현 |
| `settlement/repository/SettlementRepository.java` | JPA — 조건부 UPDATE 4종(지급요청 상태 전이), `findByIdForTransfer` |
| `settlement/repository/SettlementAdvanceRepository.java` | 창작자용 단건/전체 목록 조회(§3) |
| `settlement/repository/SettlementAdminRepository.java` | 관리자용 목록 커서 조회(§4) |
| `settlement/service/SettlementAdminService.java` | 관리자 상세/목록, 지급요청·재시도·결과 정정 버튼 API(§4·§5) |
| `settlement/service/SettlementTransferService.java` | 관리자 지급요청·재시도 접수 / outbox 소비 / 결과 정정 위임(§5) |
| `settlement/service/SettlementTransferResultService.java` | 지급요청 앞뒤 상태 변경, 결과 정정(정산+inbox 한 트랜잭션)(§5) |
| `settlement/exception/SettlementTransferRejectedException.java` | 이니시스 거절(접수 코드 아님) 신호 — DLQ로 보내 FAILED로 남김 |
| `payment/IniRequestId.java` | 이니시스 X-Request-ID 생성(정보등록·지급요청 공용) |
| `payment/service/PlatformTransferClientService.java`(infra) | 이니시스 AML "지급요청" 필드 매핑 래퍼 |
| `payment/service/IniPayReqClient.java`(infra) | 이니시스 지급요청 실제 HTTP 호출 |
| `event/event/SettlementTransferEvent.java` | 지급요청 outbox payload(정산 id, X-Request-ID) |
| `config/mq/RabbitMqManager.java`(`recordDeadLetteredTransfer`) | DLQ 도착 시 이벤트 식별·inbox FAILED+정산 FAILED 트랜잭션 묶음(§5) |
| `outbox/InboxEvent.java`, `outbox/service/InboxEventService.java` | `SETTLEMENT_TRANSFER` inbox 재실행·확인 처리 차단(조회만 허용) |
| `settlement/dto/SettlementDetailResponse.java`, `SettlementListDto.java`, `SettlementListRequest.java`, `SettlementListResponse.java`, `SettlementItemDto.java` | 관리자/창작자 공용·단건 응답 DTO |
| `settlement/dto/CreatorSettlementListDto.java`, `CreatorSettlementListResponse.java` | 창작자용 전체 목록 조회 전용 DTO |
| `settlement/dto/SettlementTransferResultUpdateRequest.java` | 관리자 결과 정정 요청 DTO(status: REQUESTED/FAILED, reason) |
| `settlement/controller/SettlementTransferTestController.java`(app) | `settlement.test-endpoint-enabled=true`일 때만 등록되는 인증 없는 연동 테스트 경로(회원 ID 5 고정) |
| `settlement/service/SettlementTestSupportService.java` | 연동 테스트용 PENDING 정산 즉석 생성(수수료 0, 최대 10만원) |
| `creator/controller/CreatorController.java`, `creator/service/CreatorService.java`(`getSettlements`/`getSettlementListForCreator`) | 창작자용 API(§3) |
| `admin/AdminController.java` | 관리자용 정산 목록/상세/지급요청/재시도/결과정정 API(§4·§5) |
| `member/domain/MemberFallback.java` | `isWithdrawn` — 탈퇴 창작자 판정(§6) |
| `payment/service/PlatformPartnerClientService.java`(infra, `markPartnerWithdrawn`) | 탈퇴 창작자 이니시스 파트너 표시 재등록(§6) |
| `db/changelog/changes/031-add-settlement-table.sql` | `settlement` 테이블 최초 생성 |
| `db/changelog/changes/036-settlement-auto-batch.sql` | 구 스키마 → 신 스키마(performance_id/enable_date/memo) 마이그레이션 |
| `db/changelog/changes/049-add-settlement-status.sql` | `status` 컬럼 추가 |
| `db/changelog/changes/073-settlement-inicis-payreq-and-pg-fee.sql` | 이니시스 지급요청 참조값/PG 수수료 컬럼 추가 |
| `db/changelog/changes/088-add-version-to-settlement.sql` | `version` 낙관적 락 컬럼 추가(기본값 0) |
| `db/changelog/changes/110-settlement-single-fee-rate.sql` | 플랫폼·PG 정수 수수료율 두 컬럼을 단일 `fee_rate NUMERIC(5,2)`로 교체 |
| `db/changelog/changes/111-settlement-transfer-attempt.sql` | 지급요청 차수·지급일자·초기화 사유 컬럼 추가 |
| `db/changelog/changes/118-settlement-transfer-failed.sql` | `transfer_event_id` 컬럼 추가 |
| `db/changelog/changes/122-add-ticket-date-settled-at.sql` | `ticket_date.settled_at` 컬럼 추가·백필 |
| `db/changelog/changes/123-settlement-unique-by-ticket-date.sql` | `settlement.ticket_date_id` 추가, 유니크 키를 `(performance_id, ticket_date_id)`로 교체 |

# 공연 신고 (Report)

> 파일 위치: `docs/REPORT_FLOW_DEV.md`
> 관련 코드: `com.yeogong.demo.report.*`
> 설계 이유(15분 5건인 이유, enum으로 바꾼 이유, 차단과 자동 연동하지 않는 이유)는
> `ReportService.createWithReporter`/`ReportReason`의 클래스·메서드 주석 참고.
> 공연 차단(Block)은 이 플로우와 완전히 별개다 — [`BLOCK_FLOW_DEV.md`](BLOCK_FLOW_DEV.md).
> 처리 결과 메일 발송 기능(`ReportProcessedMailEvent` 등)은 제거됨.

## 개요

| 항목 | 값 |
|---|---|
| 테이블 | `report` |
| 신고 대상 | 창작자가 직접 등록한 공연만(`performance.isKopisLinked() == true`면 400) |
| 생성 횟수 제한 | `@RateLimited` — 신고자 1명당 15분(900초)에 5건, 초과 시 429 |
| 상태 (`ReportStatus`) | `PENDING` → `COMPLETED` \| `REJECTED` (2단계, FSM 미사용 — 서비스 계층 가드) |
| 알림 연계 | 없음(`alarm_history`/outbox 미발행, 신고자·창작자에게 결과 안내 메일도 없음) |
| 차단(Block) 자동 연동 | 없음 — 신고해도 자동 차단되지 않음 |

## 1. 신고 생성 — `POST /report`

```
POST /report  { performanceId, reason(ReportReason) }
        │
        ▼  [@RateLimited(key=#reporter.id, capacity=5, refillPeriodSeconds=900)]
ReportService.create(request)
        │
        ▼  self.createWithReporter(reporter, request)   [@Transactional]
performancePort.findPerformanceById(performanceId)
        │
        ▼
Report.validateTarget(performance)
  └─ performance.isKopisLinked() == true → IllegalArgumentException(400)
        │
        ▼
reportPort.save(new Report(reporter, performance, reason))   [status=PENDING]
```

| 분기 | 응답 |
|---|---|
| KOPIS 연동 공연 | 400 |
| 15분 내 6번째 요청 | 429 |
| 그 외 | 200, `Report` 저장(PENDING) |

**관련 컴포넌트**
- `ReportService.create` — `self.createWithReporter(...)` 프록시 경유 호출(같은 빈 내부 직접 호출 시 `@RateLimited` AOP 우회됨)
- `Report.validateTarget` — 신고 대상 검증(엔티티는 참조 무결성만, 검증 로직은 정적 메서드로 분리)

## 2. 신고 목록/상세 조회 — `GET /admin/report/list`, `GET /admin/report/{id}`

```
GET /admin/report/list?cursorId&status&createDate&performanceId
        │
        ▼
ReportService.getAdminList(request)   [@Transactional(readOnly=true)]
        │
        ▼
ReportAdvanceRepository.getList(request)
  QueryDSL: report LEFT JOIN FETCH reporter, performance
  WHERE id < cursorId(0이면 MAX_VALUE) [AND status=?] [AND performanceId=?] [AND createDate 하루 범위]
  ORDER BY id DESC LIMIT 11
        │
        ▼
ReportListResponse(data(최대 10), hasNext, 적용된 필터 3종 그대로 반영)


GET /admin/report/{id}
        │
        ▼
ReportService.getAdminDetail(id) → findById(id) 없으면 ResourceNotFoundException(404)
        │
        ▼
ReportDetailResponse.from(report)
  creatorNickName/handledByNickName: 탈퇴 회원이면 MemberFallback.nickName → "탈퇴한 회원"
```

**관련 컴포넌트**
- `ReportAdvanceRepository` — id 내림차순 커서 + 11건 조회로 `hasNext` 판단(`InquiryAdvanceRepository`와 동일 패턴)
- `MemberFallback.nickName` — 창작자·처리자가 탈퇴(행 하드 삭제)했을 때 닉네임 대체 표시

## 3. 신고 처리 — `PATCH /admin/report/{id}`

```
PATCH /admin/report/{id}  { event(COMPLETE|REJECT), opinion }
        │
        ▼
ReportService.process(id, request)   [@Transactional]
        │
        ▼
report.assertPending()
  └─ status != PENDING → InvalidReportStatusTransitionException(400)
        │
        ▼
memberService.securityMemberRead()  (처리 관리자)
        │
        ▼
report.markHandled(admin, opinion, toStatus(event))
  COMPLETE → COMPLETED / REJECT → REJECTED
  handledBy/opinion/status/handledAt 동시 기록
```

| 결정 | 내용 |
|---|---|
| 재처리 방지 | `assertPending()`을 관리자 조회보다 먼저 호출 — 이미 처리된 신고면 관리자 정보 조회 자체를 안 함 |
| 결과 안내 | 메일 발송 없음(task.md 1번) — 확인은 `GET /admin/report/{id}` 재조회로 대체 |

**관련 컴포넌트**
- `Report.markHandled` — `assertPending()` 재검증 후 담당자·소견·상태·처리일시를 한 번에 기록

## 4. 회원 탈퇴 연계

```
AdminController(회원 탈퇴 경로) 등에서
        │
        ▼
reportPort.deleteAllByReporterId(memberId)
  DELETE FROM Report WHERE reporter.id = memberId   (행째 삭제)
```

| 결정 | 내용 |
|---|---|
| 신고자 탈퇴 | 작성한 신고 행 자체를 삭제(이력 미보존) |
| 피신고 창작자 탈퇴 | `Report` 행은 남고 `performance.member`/`handledBy`가 탈퇴 회원을 가리킬 수 있음 → 조회 시 `MemberFallback`으로 대체 표시 |

## 데이터 모델 — `report`

| 컬럼 | 설명 |
|---|---|
| `id` | PK, `BIGSERIAL` |
| `member_id` | 신고자. `Report.reporter`, FK, NOT NULL |
| `performance_id` | 신고당한 공연. FK, NOT NULL |
| `reason` | `ReportReason` enum 문자열(059에서 자유 텍스트 → enum 정규화, 안 맞는 기존 값은 `ETC`로 백필) |
| `status` | `PENDING`/`COMPLETED`/`REJECTED` |
| `handled_by_id` | 처리 관리자. 처리 전 NULL |
| `opinion` | 처리 소견. 처리 전 NULL |
| `handled_at` | 처리 일시. 처리 전 NULL |
| `create_date`, `update_date` | `BaseTime` |

인덱스: `member_id`, `performance_id`, `status` 각각 단일 컬럼.

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `report/Report.java` | 엔티티, `validateTarget`/`assertPending`/`markHandled` |
| `report/ReportReason.java` | 신고 사유 enum + 한글 라벨 |
| `report/ReportStatus.java` | `PENDING`/`COMPLETED`/`REJECTED` + 한글 라벨 |
| `report/ReportEvent.java` | 처리 이벤트(`COMPLETE`/`REJECT`) |
| `report/exception/InvalidReportStatusTransitionException.java` | 재처리 시도 시 400 |
| `report/service/ReportService.java` | 생성/목록·상세 조회/처리 |
| `report/port/ReportPort.java`, `report/adapter/ReportPersistenceAdapter.java` | out port·구현 |
| `report/repository/ReportRepository.java` | JPA, `deleteAllByReporterId` |
| `report/repository/ReportAdvanceRepository.java` | QueryDSL 커서 목록 조회(§2) |
| `report/dto/ReportCreateRequest.java`, `ReportProcessRequest.java`, `ReportListRequest.java`, `ReportListDto.java`, `ReportListResponse.java`, `ReportDetailResponse.java` | 요청/응답 DTO |
| `app/.../report/ReportController.java` | `POST /report` |
| `app/.../admin/AdminController.java` | `GET /admin/report/list`, `GET /admin/report/{id}`, `PATCH /admin/report/{id}`, 탈퇴 시 `deleteAllByReporterId` 호출 |
| `member/domain/MemberFallback.java` | 탈퇴 회원 닉네임 대체 표시 |
| `db/changelog/changes/047-add-report-table.sql` | `report` 테이블·인덱스 생성 |
| `db/changelog/changes/059-normalize-report-reason-to-enum.sql` | `reason` 자유 텍스트 → enum 정규화, 불일치 값 `ETC` 백필 |

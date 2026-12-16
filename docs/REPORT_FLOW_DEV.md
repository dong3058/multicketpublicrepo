# 공연 신고(Report) 플로우

> 파일 위치: `docs/REPORT_FLOW_DEV.md`
> 설계 배경(왜 15분 5건인지, 왜 enum으로 바꿨는지, 왜 차단과 무관한지)은 문서가 아니라
> `ReportService.createWithReporter`/`ReportService.process`/`ReportReason`의 클래스·메서드
> 주석 참고. 공연 차단(Block)은 이 플로우와 완전히 별개다 —
> [`BLOCK_FLOW_DEV.md`](BLOCK_FLOW_DEV.md) 참고. 신고자·창작자에 대한 처리 결과 메일 발송 기능은
> task.md 1번에 따라 제거했다(`ReportProcessedMailEvent`/`ReportResultMailSend`/
> `ReportNoticeMailSend` 등 관련 클래스 전부 삭제).

## 1. 신고 생성 — `POST /report`

```
POST /report  { performanceId, reason(ReportReason), content }
        │
        ▼
ReportService.create(request) → self.createWithReporter(reporter, request)
        │  [@RateLimited: 신고자당 15분 5건]
        ▼
performance.getKopisId() != null?
  └─ Yes → IllegalArgumentException(400) — 창작자 등록 공연만 신고 대상
        │  No
        ▼
Report 저장 (PENDING)
```

**관련 컴포넌트**
- `ReportService.createWithReporter` — 신고 생성 본체, `@RateLimited`(Bucket4j)로 도배성 신고 차단
- `ReportReason` — 신고 사유 enum(자유 텍스트 아님)

---

## 2. 신고 처리 — `PATCH /admin/report/{id}`

```
PATCH /admin/report/{id}  { status, opinion }
        │
        ▼
ReportService.process(id, request)
        │
        ▼
report.markHandled(admin, opinion, newStatus)   ← PENDING 아니면 예외
```

신고자·창작자에 대한 처리 결과 안내 메일은 발송하지 않는다(task.md 1번) — 처리 결과 확인은 관리자
콘솔 조회(`GET /admin/report/{id}`)로 대체한다.

**관련 컴포넌트**
- `ReportService.process` — 상태 반영만 하고 끝난다(메일 발송 없음)

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `report/Report.java`, `ReportReason.java`, `ReportStatus.java` | 엔티티/사유·상태 enum |
| `report/service/ReportService.java` | 생성/처리 |
| `report/ReportController.java`, `admin/AdminController.java` | API |
| `047-add-report-table.sql`, `059-normalize-report-reason-to-enum.sql` | 스키마 변경 |

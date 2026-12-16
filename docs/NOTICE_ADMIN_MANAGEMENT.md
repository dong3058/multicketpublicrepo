# 공고 관리자 CRUD — 작성자/제목/목록·상세/필터

> 파일 위치: `docs/NOTICE_ADMIN_MANAGEMENT.md`
> 왜 작성자를 추가했는지 등 설계 배경은 `NoticeService.saveNotice`/`Notice` 클래스 주석 참고.

---

## 1. 공고 등록 — 작성자 자동 기록

```
POST /admin/notice  { type, title, content, expireDate, ... }
        │
        ▼
NoticeService.saveNotice(request)
        │
        ▼
writer = memberService.securityMemberRead()   ← 현재 로그인한 관리자(SecurityContext)
        │
        ▼
Notice 저장 (writer FK 포함)
```

**관련 컴포넌트**
- `NoticeService.saveNotice` — 요청 DTO가 아니라 서버가 직접 로그인 컨텍스트에서 작성자를 읽어 저장

---

## 2. 관리자 목록/상세 조회

```
GET /admin/notice  { cursorId, type?, expireDate? }   (NoticeListRequest)
        │
        ▼
NoticeService.getAdminList(request)
        │
        ▼
NoticeAdvanceRepository.getList(request)
  id.lt(cursorId) 커서 + limit(11)(11번째 존재 여부로 hasNext 판정)
  leftJoin(notice.writer, writer).fetchJoin()   ← 작성자 N+1 방지
        │
        ▼
NoticeListResponse { items: NoticeListDto[] (title, type, expireDate, writerId, writerEmail), hasNext }


GET /admin/notice/{id}
        │
        ▼
NoticeService.getAdminDetail(id)
        │
        ▼
findById(id)   ← noticeRepository.findById(id) 그대로, 목록과 달리 QueryDSL/fetch join 없음
        │
        ▼
NoticeDetailResponse.from(notice) { 전체 필드 + writerId, writerEmail }
```

**관련 컴포넌트**
- `NoticeService.getAdminList`/`getAdminDetail` — 컨트롤러와 저장소 사이의 얇은 위임 메서드
- `NoticeAdvanceRepository.getList` — `ReportAdvanceRepository`와 동일한 커서 페이징 골격을 따르는
  관리자 목록 조회(QueryDSL, 작성자 fetch join으로 N+1 방지)
- `NoticeListDto`/`NoticeDetailResponse` — 작성자 `id`/`email`을 담는 관리자 전용 응답 DTO. 공개
  응답(`NoticeResponse`)과는 완전히 분리된 별도 타입

---

## 데이터 모델 (`notice` 테이블, 추가된 컬럼)

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `title` | VARCHAR(200) NOT NULL | 신규/수정 요청은 `@NotBlank` 검증. 마이그레이션 시점의 기존 행은 `'공지'` 기본값으로 채움(이후 신규 저장에는 적용되지 않음) |
| `writer_id` | FK(`member.id`), nullable | 등록한 관리자. `@ManyToOne(LAZY)` |

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `notice/Notice.java` | `title`/`writer` 컬럼 추가 |
| `notice/repository/NoticeAdvanceRepository.java` | 관리자용 커서 목록/상세 조회(QueryDSL) |
| `notice/dto/NoticeListRequest.java`, `NoticeListDto.java`, `NoticeListResponse.java`, `NoticeDetailResponse.java` | 관리자 전용 조회 DTO |
| `notice/dto/NoticeCreateRequest.java`, `NoticeUpdateRequest.java` | `title` 필수화 |
| `admin/AdminController.java` | `GET /admin/notice`, `GET /admin/notice/{id}`, `PATCH /admin/notice/{id}`, `DELETE /admin/notice/{id}` |
| `db/changelog/changes/051-add-notice-title-writer-update-policy-target-platform.sql` | `title`/`writer` 컬럼 추가 |

# 공지 관리자 CRUD

> 파일 위치: `docs/NOTICE_ADMIN_MANAGEMENT.md`
> 관련 코드: `com.yeogong.demo.notice.*`, `com.yeogong.demo.admin.service.AdminService`
> 설계 이유(제목·작성자·앱버전을 왜 전 타입 공통 필수로 뒀는지 등)는 `Notice`/`NoticeService`의 클래스·메서드 주석 참고.
> 폴링 캐시 무효화 메커니즘은 `NOTICE_URGENT_POLLING_FLOW.md` §2, MAINTENANCE 타입 전용 로컬 캐시는 `MAINTENANCE_MODE_FLOW.md` 참고.

## 개요

| 항목 | 값 |
|---|---|
| 엔드포인트 | `POST`/`GET`/`PATCH`/`DELETE /admin/notice`, `GET /admin/notice/{id}` (`AdminController`) |
| 등록 경유 | `AdminController` → `AdminService.saveNotice`(얇은 `@Transactional` 위임) → `NoticeService.saveNotice` |
| 작성자 | 요청 DTO로 안 받음 — `memberService.securityMemberRead()`로 로그인한 관리자를 `writer`로 저장 |
| 수정 방식 | `Notice.update(...)`로 기존 행 전체 교체(필드 전체 재전송, append-only 아님) |
| 삭제 방식 | `noticePort.delete(notice)` 하드 삭제 |
| `writer_id` FK | 제약 없음(`@ForeignKey(NO_CONSTRAINT)`, 089 마이그레이션에서 실제 FK 삭제) — 회원 탈퇴 하드 삭제와 무관하게 공고는 남음 |

### 타입별 `updatePolicy`/`targetPlatforms`/`maintenanceStartDate` 필수·금지 — `NoticeService.validateTypeSpecificFields`/`validateMaintenanceStartDate`

| 타입 | `updatePolicy` | `targetPlatforms` | `maintenanceStartDate` |
|---|---|---|---|
| `APP_UPDATE` | 필수(`RECOMMENDED`/`FORCED`) | 필수, `IOS`/`ANDROID`만(`ALL` 불가) | 금지 |
| `URGENT` | 금지 | 필수, `IOS`/`ANDROID`/`ALL` 모두 허용 | 금지 |
| `MAINTENANCE` | 금지 | 필수, `IOS`/`ANDROID`/`ALL` 모두 허용 | 필수, `expireDate`보다 이전이어야 함 |
| `CANCEL_REFUND_FREE`/`CANCEL_REFUND_PAID`/`SETTLEMENT_GUIDE` | 금지 | 금지 | 금지 |

위반 시 전부 `IllegalArgumentException`(400). `title`/`content`/`expireDate`/`memberType`/`appVersionId`는 타입과 무관하게 전 타입 공통 필수(`@NotBlank`/`@NotNull`).

## 1. 공고 등록 — `POST /admin/notice`

```
POST /admin/notice  { type, title, content, expireDate, updatePolicy?, targetPlatforms?,
                       maintenanceStartDate?, memberType, appVersionId }
        │
        ▼
AdminController.saveNotice(request) → AdminService.saveNotice(request)   [@Transactional]
        │
        ▼
NoticeService.saveNotice(request)   [@Transactional]
        │
        ▼
validateTypeSpecificFields(type, updatePolicy, targetPlatforms)   ← 위 표, 위반 시 400
        │
        ▼
validateMaintenanceStartDate(type, maintenanceStartDate, expireDate)   ← MAINTENANCE만 검사
        │
        ▼
appVersion = appVersionPort.findById(appVersionId)   ← 없으면 404
        │
        ▼
writer = memberService.securityMemberRead()   ← 로그인한 관리자(SecurityContext)
        │
        ▼
noticePort.save(new Notice(writer, type, title, content, expireDate, maintenanceStartDate,
                            updatePolicy, targetPlatforms, memberType, appVersion))
        │
        ▼
저장된 타입이 APP_UPDATE/URGENT/MAINTENANCE?
  └─ Yes → outbox(URGENT_NOTICE_CACHE_EVICT) 발행   (NOTICE_URGENT_POLLING_FLOW.md §2)
저장된 타입이 MAINTENANCE?
  └─ Yes → targetPlatforms마다 outbox(MAINTENANCE_REDIS_EVICT) 발행   (MAINTENANCE_MODE_FLOW.md §1)
```

**관련 컴포넌트**
- `NoticeService.saveNotice` — 검증 → 앱버전 조회 → 작성자 채우기 → 저장 → 캐시 무효화 outbox를 한 트랜잭션에 묶는 진입점
- `AdminService.saveNotice` — `AdminController`와 `NoticeService` 사이의 얇은 위임 메서드

## 2. 공고 수정 — `PATCH /admin/notice/{id}`

```
PATCH /admin/notice/{id}  { type, title, content, expireDate, updatePolicy?, targetPlatforms?,
                             maintenanceStartDate?, memberType, appVersionId }
        │
        ▼
NoticeService.updateNotice(id, request)   [@Transactional]
        │
        ▼
validateTypeSpecificFields() / validateMaintenanceStartDate()   ← 등록과 동일
        │
        ▼
notice = findById(id)   ← 없으면 404
appVersion = findAppVersion(appVersionId)
wasPollTarget = 수정 전 타입이 APP_UPDATE/URGENT/MAINTENANCE였는가
        │
        ▼
notice.update(type, title, content, expireDate, maintenanceStartDate,
              updatePolicy, targetPlatforms, memberType, appVersion)   ← 필드 전체 교체
        │
        ▼
수정 전/후 타입 중 하나라도 APP_UPDATE/URGENT/MAINTENANCE?
  └─ Yes → outbox(URGENT_NOTICE_CACHE_EVICT) 발행
수정 전 또는 후 타입이 MAINTENANCE?
  └─ Yes → 수정 전·후 targetPlatforms 합집합마다 outbox(MAINTENANCE_REDIS_EVICT) 발행
```

**관련 컴포넌트**
- `NoticeService.updateNotice` — 수정 전/후 타입을 모두 고려해 캐시 무효화 대상을 판단

## 3. 공고 삭제 — `DELETE /admin/notice/{id}`

```
DELETE /admin/notice/{id}
        │
        ▼
NoticeService.deleteNotice(id)   [@Transactional]
        │
        ▼
notice = findById(id)   ← 없으면 404
wasPollTarget = 삭제 전 타입이 APP_UPDATE/URGENT/MAINTENANCE였는가
        │
        ▼
noticePort.delete(notice)   ← 하드 삭제
        │
        ▼
wasPollTarget?
  └─ Yes → outbox(URGENT_NOTICE_CACHE_EVICT) 발행
삭제 전 타입이 MAINTENANCE?
  └─ Yes → 삭제 전 targetPlatforms마다 outbox(MAINTENANCE_REDIS_EVICT) 발행
```

## 4. 관리자 목록/상세 조회

```
GET /admin/notice  { cursorId, type?, expireDate? }   (NoticeListRequest)
        │
        ▼
NoticeService.getAdminList(request)   [@Transactional(readOnly = true)]
        │
        ▼
NoticeAdvanceRepository.getList(request)
  notice.id.lt(cursorId == 0 ? MAX_VALUE : cursorId)
  type 지정 시 notice.type.eq(type)
  expireDate 지정 시 그 날짜 하루 범위(goe 자정 ~ lt 다음날 자정)로 비교
  leftJoin(notice.writer, writer).fetchJoin()   ← 작성자 N+1 방지
  orderBy(id.desc()).limit(11)   ← 11번째 존재 여부로 hasNext 판정
        │
        ▼
NoticeListResponse { items: NoticeListDto[], hasNext, type, expireDate }


GET /admin/notice/{id}
        │
        ▼
NoticeService.getAdminDetail(id)   [@Transactional(readOnly = true)]
        │
        ▼
findById(id)   ← noticeRepository.findById 그대로, 목록과 달리 fetch join 없음
        │
        ▼
NoticeDetailResponse.from(notice)   { 전체 필드 + writerId, writerEmail, updateDate }
```

| DTO | 담는 작성자 정보 | 비고 |
|---|---|---|
| `NoticeListDto`/`NoticeDetailResponse` | `writerId`/`writerEmail`(`MemberFallback.email`) | 마이그레이션 이전 공고·작성자 탈퇴 시 둘 다 `null` |
| `NoticeResponse`(공개 응답) | 없음 | `NOTICE_URGENT_POLLING_FLOW.md` 참고 |

**관련 컴포넌트**
- `NoticeService.getAdminList`/`getAdminDetail` — 컨트롤러와 저장소 사이의 얇은 위임 메서드
- `NoticeAdvanceRepository.getList` — `ReportAdvanceRepository`와 동일한 커서 페이징 골격, 작성자 fetch join으로 N+1 방지
- `MemberFallback.email` — 작성자 `Member`가 null(마이그레이션 이전/탈퇴)이어도 안전하게 `null` 반환

## 데이터 모델 — `notice` 테이블(관리자 CRUD 관련 컬럼)

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `title` | VARCHAR(200) NOT NULL | 전 타입 공통 필수(`@NotBlank`). 051 마이그레이션 시점 기존 행은 `'공지'` 기본값 |
| `writer_id` | BIGINT, FK 제약 없음 | 등록한 관리자. `@ManyToOne(LAZY)`, 마이그레이션 이전 공고는 `null` |
| `update_policy` | VARCHAR(20), nullable | `APP_UPDATE`만 값을 가짐(`RECOMMENDED`/`FORCED`) |
| `notice_target_platform` | 자식 테이블(`notice_id`, `platform`) | `APP_UPDATE`/`URGENT`/`MAINTENANCE`만 값을 가짐 |
| `maintenance_start_date` | TIMESTAMP, nullable | `MAINTENANCE`만 값을 가짐. 053 마이그레이션에서 추가 |
| `member_type` | VARCHAR(20) NOT NULL | 072 마이그레이션에서 추가, 기존 행은 `AUDIENCE`로 백필. 공개 게시판 목록(`/notice/list`)만 이 값으로 필터링하고 그 외 조회(관리자 목록, 폴링, 최신 1건)는 필터링하지 않음 |
| `app_version_id` | BIGINT NOT NULL, FK | 전 타입 공통 필수. 072 마이그레이션에서 추가, 기존 행은 플레이스홀더 `AppVersion(IOS, 1.00)`으로 백필 |
| `expire_date` | TIMESTAMP NOT NULL | 053 마이그레이션에서 전 타입 공통 필수로 전환, 그 전까지 없던 타입은 `2099-12-31 23:59:59`로 백필 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `domain/src/main/java/com/yeogong/demo/notice/Notice.java` | 엔티티. `update(...)`로 필드 전체 교체 |
| `domain/src/main/java/com/yeogong/demo/notice/NoticeType.java` | 공고 타입 enum |
| `domain/src/main/java/com/yeogong/demo/notice/NoticeUpdatePolicy.java` | `RECOMMENDED`/`FORCED` |
| `domain/src/main/java/com/yeogong/demo/notice/service/NoticeService.java` | 등록/수정/삭제/관리자 조회 + 타입별 검증(§1~§4) |
| `domain/src/main/java/com/yeogong/demo/notice/port/NoticePort.java`, `notice/adapter/NoticePersistenceAdapter.java` | out port·구현 |
| `domain/src/main/java/com/yeogong/demo/notice/repository/NoticeRepository.java` | JPA 기본 조회 |
| `domain/src/main/java/com/yeogong/demo/notice/repository/NoticeAdvanceRepository.java` | 관리자 목록 커서 조회(QueryDSL, §4) |
| `domain/src/main/java/com/yeogong/demo/notice/dto/NoticeCreateRequest.java`, `NoticeUpdateRequest.java` | 등록/수정 요청 DTO |
| `domain/src/main/java/com/yeogong/demo/notice/dto/NoticeListRequest.java`, `NoticeListDto.java`, `NoticeListResponse.java`, `NoticeDetailResponse.java` | 관리자 전용 조회 DTO |
| `domain/src/main/java/com/yeogong/demo/admin/service/AdminService.java` (`saveNotice`) | `NoticeService.saveNotice`로의 위임 |
| `app/src/main/java/com/yeogong/demo/admin/AdminController.java` | `POST`/`GET`/`PATCH`/`DELETE /admin/notice`, `GET /admin/notice/{id}` |
| `domain/src/main/java/com/yeogong/demo/member/domain/MemberFallback.java` | 탈퇴·마이그레이션 이전 작성자의 이메일 안전 조회 |
| `db/changelog/changes/007-add-notice-table.sql` | `notice` 테이블 최초 생성 |
| `db/changelog/changes/046-add-notice-expire-date.sql` | `expire_date` 추가(당시 nullable) |
| `db/changelog/changes/051-add-notice-title-writer-update-policy-target-platform.sql` | `title`/`writer_id`/`update_policy`/`notice_target_platform` 추가 |
| `db/changelog/changes/053-add-maintenance-fields-to-notice.sql` | `maintenance_start_date` 추가, `expire_date` NOT NULL 전환 |
| `db/changelog/changes/072-notice-member-type-and-app-version.sql` | `member_type`/`app_version_id` 추가 |
| `db/changelog/changes/089-drop-member-fk-for-withdrawal.sql` | `writer_id` FK 제약 삭제(회원 하드 삭제 대비) |

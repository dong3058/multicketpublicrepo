# 점검(서비스 점검) 모드 — 필터 차단 + 로컬 캐시

> 파일 위치: `docs/MAINTENANCE_MODE_FLOW.md`
> 이 문서는 최초 구현(별도 `Maintenance` 엔티티) 이후 `Maintenance`가 `Notice`(`NoticeType.MAINTENANCE`)에
> 통합된 **현재 구조**를 설명한다. 이전 구조는 git history 참고.

> 설계 배경(왜 Notice에 통합했는지, 왜 로컬 캐시를 쓰는지, DeviceType.ALL의 의미)은 문서가 아니라
> `NoticeType`/`NoticeService.validateMaintenanceStartDate`/`MaintenanceFilter`의 클래스·메서드
> 주석 참고.

---

## 1. 점검 공지 등록/수정/삭제 (관리자 — 기존 `Notice` CRUD 재사용)

```
POST /admin/notice  { type: MAINTENANCE, maintenanceStartDate, expireDate, content, targetPlatforms }
        │
        ▼
NoticeService.saveNotice(request)
        │
        ▼
validateTypeSpecificFields()   ← targetPlatforms 필수(TARGET_PLATFORM_REQUIRED_TYPES에 MAINTENANCE 포함)
        │
        ▼
validateMaintenanceStartDate()   ← MAINTENANCE 타입만: 시작일시 필수 + expireDate보다 이전이어야 함
  └─ 실패 → 예외, 저장하지 않음
        │
        ▼
Notice 저장
        │
        ▼
MAINTENANCE 타입이면 targetPlatforms 각각에 MaintenanceRedisEvictEvent 발행
  ← 로컬 캐시에 남은 "점검 없음"을 지워 새 점검이 바로 걸리게 함


PATCH /admin/notice/{id}  { ... }
        │
        ▼
NoticeService.updateNotice(id, request)
        │
        ▼
수정 전 타입이 MAINTENANCE였다면 그때의 targetPlatforms를 미리 복사
        │
        ▼
Notice 갱신 (검증은 저장과 동일)
        │
        ▼
"이전 targetPlatforms ∪ 이후 targetPlatforms"(수정 후에도 MAINTENANCE라면) 각각에
MaintenanceRedisEvictEvent 발행


DELETE /admin/notice/{id}
        │
        ▼
NoticeService.deleteNotice(id)
        │
        ▼
삭제 전 타입이 MAINTENANCE였다면 그 시점 targetPlatforms 전부에 MaintenanceRedisEvictEvent 발행
        │
        ▼
noticeRepository.delete(notice)   ← 하드 삭제(soft-delete 아님)
```

**관련 컴포넌트**
- `NoticeService` — MAINTENANCE 타입 전용 검증(`validateMaintenanceStartDate`)과 캐시 무효화 이벤트
  발행을 기존 공지 CRUD 메서드(`saveNotice`/`updateNotice`/`deleteNotice`)에 얹은 서비스
- `MaintenanceRedisEvictEvent` — 실제 로컬 캐시 무효화와 분리된 이벤트(이름은 Redis 시절 그대로). `OutboxEventPublisher`로
  `outbox_event`에 적재만 하고, 실제 삭제는 CDC → RabbitMQ를 거쳐
  `RabbitMqManager.processByType()`가 담당([`OUTBOX_CDC_FLOW_DEV.md`](OUTBOX_CDC_FLOW_DEV.md) 참고)

---

## 2. 요청 차단 필터 (`MaintenanceFilter`)

```
[모든 HTTP 요청]
        │
        ▼
/admin/** 또는 로그인 경로(/member/request/login, /api/v1/member/oauth2/login,
/api/v1/member/token/refresh, /oauth2/**, /login/**)?
  └─ Yes → AntPathMatcher로 걸러 그대로 통과(필터 예외)
        │  No
        ▼
resolve(DeviceType.ALL)   ← ALL 대상 점검을 플랫폼과 무관하게 항상 먼저 확인
  └─ 활성 점검 있음 → 503 즉시 차단
        │  없음
        ▼
deviceType = deviceTypeResolver.resolve(request)   ← WEB/IOS/ANDROID 판별
        │
        ▼
WEB? → 통과(WEB은 플랫폼별 점검 대상이 아님)
        │  IOS/ANDROID
        ▼
resolve(deviceType)   ← 플랫폼별 점검 확인
  └─ 활성 점검 있음 → 503 즉시 차단 / 없음 → 통과

resolve(targetOs) 내부: maintenanceCacheService.getActiveMaintenance(targetOs)로 로컬 캐시 조회
  ├─ 캐시에 있음 → 저장된 점검(진행 중 또는 다음 예정, 없으면 "점검 없음")을 지금 시각과 비교
  │     └─ 시작 ≤ 지금 ≤ 종료일 때만 차단
  └─ 캐시에 없음(최초 조회·만료·무효화 후) → NoticePort.findCurrentOrUpcomingMaintenance()로 DB 조회
        (끝나지 않은 점검 중 시작이 가장 이른 1건) 후 플랫폼별로 저장
        만료 = min(10분, 예정이면 시작 시각까지 / 진행 중이면 종료 시각까지)
```

**관련 컴포넌트**
- `MaintenanceFilter` — 모든 요청을 가로채 점검 여부를 확인하는 서블릿 필터, `/admin/**`·로그인
  경로는 예외
- `MaintenanceCacheService` — 플랫폼별(`ALL` 포함) 점검 조회 결과를 최대 10분 담는 Caffeine 로컬 캐시.
  점검 시작·종료 시각에 맞춰 더 일찍 만료되고, `MAINTENANCE_REDIS_EVICT`를 소비한 인스턴스에서 바로 비워짐
- `NoticeAdvanceRepository.findCurrentOrUpcomingMaintenance` — 로컬 캐시 미스 시 QueryDSL DB 조회
  (`targetPlatforms MEMBER OF` + `type = MAINTENANCE` + `expireDate >= now`, `maintenanceStartDate` 오름차순 1건)

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `notice/NoticeType.java` | `MAINTENANCE` 타입 추가 |
| `notice/Notice.java` | `maintenanceStartDate` 컬럼 추가 |
| `notice/repository/NoticeAdvanceRepository.java` | `findCurrentOrUpcomingMaintenance`(QueryDSL, 로컬 캐시 미스 시 조회) |
| `notice/service/MaintenanceCacheService.java` | 플랫폼별 점검 로컬 캐시 |
| `notice/service/NoticeService.java` | 점검 검증·캐시 무효화 로직 |
| `notice/dto/NoticeCreateRequest.java`, `NoticeUpdateRequest.java` | `maintenanceStartDate` 필드 |
| `security/filter/MaintenanceFilter.java` | 요청 차단 필터 |
| `event/event/MaintenanceRedisEvictEvent.java`, `config/RabbitMqManager.java` | 캐시 무효화 이벤트 발행/소비(Outbox→CDC→MQ) |
| `config/SecurityConfig.java` | 필터 체인에 `MaintenanceFilter` 등록 |
| `UserLog/domain/DeviceType.java` | `ALL` 값 추가 |
| `db/changelog/changes/053-add-maintenance-fields-to-notice.sql` | `Notice` 컬럼 추가(`expire_date` NOT NULL 포함) — 별도 `maintenance` 테이블 생성 changeset은 없앰 |

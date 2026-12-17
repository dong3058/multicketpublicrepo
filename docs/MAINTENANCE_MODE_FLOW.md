# 점검(서비스 점검) 모드 — 필터 차단 + 로컬 캐시

> 파일 위치: `docs/MAINTENANCE_MODE_FLOW.md`
> 관련 코드: `com.yeogong.demo.notice.*`(점검 데이터), `com.yeogong.demo.security.filter.MaintenanceFilter`(차단)
> 이 문서는 별도 `Maintenance` 엔티티가 `Notice`(`NoticeType.MAINTENANCE`)에 통합된 **현재 구조**를 다룬다.
> 설계 이유(통합 이유, 로컬 캐시로 바꾼 이유 — k6 부하 테스트에서 발견한 DB 커넥션 고갈)는 `NoticeType`/
> `MaintenanceCacheService`/`MaintenanceFilter`의 클래스 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| 점검 데이터 | `Notice` 테이블의 `type = MAINTENANCE` 행(별도 `maintenance` 테이블 없음) |
| 점검 구간 | `maintenanceStartDate`(시작, MAINTENANCE 전용 컬럼) ~ `expireDate`(종료, 전체 타입 공통 컬럼 재사용) |
| 차단 캐시 | `MaintenanceCacheService` — 인스턴스 로컬 Caffeine, 플랫폼별(`ALL` 포함) 최대 10분 |
| 캐시 무효화 | 등록/수정/삭제 시 `MAINTENANCE_REDIS_EVICT` outbox 발행 → CDC → RabbitMQ → 소비한 인스턴스만 즉시 비움(이름은 옛 Redis 캐시 시절 그대로) |
| 차단 대상 플랫폼 | `ALL`(전체) 또는 `IOS`/`ANDROID`/`WEB` 개별 — `WEB`은 `ALL` 대상 점검에만 걸림(플랫폼별 점검 대상 아님) |

## 1. 점검 공고 등록/수정/삭제 (관리자 — `Notice` CRUD 재사용)

```
POST /admin/notice  { type: MAINTENANCE, title, content, expireDate, maintenanceStartDate,
                       targetPlatforms, memberType, appVersionId }
        │
        ▼
NoticeService.saveNotice(request)   [@Transactional]
        │
        ▼
validateTypeSpecificFields(type, updatePolicy, targetPlatforms)
  ├─ updatePolicy 지정됨 → IllegalArgumentException("MAINTENANCE 타입은 updatePolicy를 지정할 수 없습니다")
  └─ targetPlatforms 비어있음 → IllegalArgumentException(필수)
        │
        ▼
validateMaintenanceStartDate(type, maintenanceStartDate, expireDate)
  ├─ maintenanceStartDate 없음 → IllegalArgumentException(필수)
  └─ maintenanceStartDate ≥ expireDate → IllegalArgumentException(시작은 종료보다 이전이어야 함)
        │
        ▼
findAppVersion(appVersionId)   ← 모든 타입 공통 필수(APP_VERSION_FLOW.md §3)
  └─ 없음 → ResourceNotFoundException(404)
        │
        ▼
noticePort.save(new Notice(...))
        │
        ▼
type == MAINTENANCE → targetPlatforms 각각에 outbox 발행
  outboxEventPublisher.publish(MAINTENANCE_REDIS_EVICT, MaintenanceRedisEvictEvent(os))
  (+ URGENT_POLL_TYPES 공통으로 URGENT_NOTICE_CACHE_EVICT도 별도 발행 — NOTICE_URGENT_POLLING_FLOW.md 참고)


PATCH /admin/notice/{id}  { ... }
        │
        ▼
NoticeService.updateNotice(id, request)   [@Transactional]
        │
        ▼
수정 전 타입이 MAINTENANCE였으면 그때의 targetPlatforms를 먼저 복사해 둠
        │
        ▼
검증(위와 동일) → findAppVersion → notice.update(...) — in-place
        │
        ▼
"수정 전 targetPlatforms ∪ 수정 후(여전히 MAINTENANCE라면) targetPlatforms" 각각에
MAINTENANCE_REDIS_EVICT 발행


DELETE /admin/notice/{id}
        │
        ▼
NoticeService.deleteNotice(id)   [@Transactional]
        │
        ▼
삭제 전 타입이 MAINTENANCE였으면 그 시점 targetPlatforms 전부에 MAINTENANCE_REDIS_EVICT 발행
        │
        ▼
noticePort.delete(notice)   ← 하드 삭제
```

| 타입별 필드 규칙 | updatePolicy | targetPlatforms | maintenanceStartDate |
|---|---|---|---|
| `MAINTENANCE` | 지정 불가 | 필수(`IOS`/`ANDROID`/`ALL`) | 필수, `< expireDate` |
| `APP_UPDATE` | 필수 | 필수(`IOS`/`ANDROID`만, `ALL` 불가) | 지정 불가 |
| `URGENT` | 지정 불가 | 필수(`IOS`/`ANDROID`/`ALL`) | 지정 불가 |
| 그 외 | 지정 불가 | 지정 불가 | 지정 불가 |

**관련 컴포넌트**
- `NoticeService.validateTypeSpecificFields`/`validateMaintenanceStartDate` — 타입별 필드 조합 검증
- `NoticeService.findAppVersion` — 모든 공고 공통으로 참조하는 `appVersionId` 존재 검증
- `MaintenanceRedisEvictEvent` — `OutboxEventPublisher`로 도메인 변경과 같은 트랜잭션에 적재, 실제 무효화는 CDC → RabbitMQ 소비 시점(`RabbitMqManager`)에 수행 — 롤백 시 캐시만 먼저 비는 불일치를 막기 위함

## 2. 요청 차단 필터 (`MaintenanceFilter`)

```
[모든 HTTP 요청]  (SecurityConfig: LoginFilter 앞, 즉 인증·JWT 검증보다 먼저 실행)
        │
        ▼
isExempt(path)?  AntPathMatcher로 아래 패턴 매칭
  /api/v1/admin/**, /api/v1/member/request/login, /api/v1/member/oauth2/login,
  /api/v1/member/token/refresh, /api/v1/oauth2/**, /login/**(OAuth2 콜백)
  └─ Yes → filterChain.doFilter() 그대로 통과(캐시 조회조차 안 함)
        │  No
        ▼
findActiveBlock(request)
  ① resolve(DeviceType.ALL)   ← 플랫폼 무관 점검을 항상 먼저 확인
      └─ 있음 → 차단
  ② deviceType = deviceTypeResolver.resolve(request)
      WEB → 통과(ALL 대상이 아니면 WEB은 점검 대상 아님)
      IOS/ANDROID → resolve(deviceType)
          └─ 있음 → 차단 / 없음 → 통과

resolve(targetOs) = maintenanceCacheService.getActiveMaintenance(targetOs)
  ├─ 캐시 히트 → 저장된 "진행 중/다음 예정 점검"(or 없음)을 지금 시각과 시작~종료 구간 비교
  │              구간 안일 때만 ActiveMaintenance 반환
  └─ 캐시 미스(최초 조회·만료·무효화 후)
        → noticePort.findCurrentOrUpcomingMaintenance(targetOs, now)
           (QueryDSL: type=MAINTENANCE AND targetPlatforms contains targetOs AND expireDate≥now,
            maintenanceStartDate 오름차순 1건 — 없으면 Optional.empty())
        → 플랫폼별로 캐싱, 만료 = min(10분, 다음 상태변화 시각까지 — 예정이면 시작/진행 중이면 종료)

차단 시 → 503 SERVICE_UNAVAILABLE
  { message: notice.content(없으면 "현재 서비스 점검 중입니다."), data: endDate(점검 종료 시각) }
```

**관련 컴포넌트**
- `MaintenanceFilter` — `SecurityConfig`에서 `LoginFilter`보다 앞에 등록되는 서블릿 필터(인증조차 돌기 전에 차단)
- `MaintenanceCacheService` — 플랫폼별(`ALL` 포함) Caffeine 캐시, 값은 "진행 중이거나 다음에 시작할 점검 1건"(또는 없음)
- `MaintenanceCacheService.expireAfter` — 만료 시간을 `MAX_CACHE_DURATION`(10분)과 "다음 상태 전환 시각까지 남은 시간" 중 짧은 쪽으로 계산 — 시작 전 점검은 무효화 이벤트가 없어도 시작 시각에 맞춰 캐시가 스스로 끊어짐
- `NoticeAdvanceRepository.findCurrentOrUpcomingMaintenance` — 캐시 미스 시에만 타는 QueryDSL 조회

## 데이터 모델 — 점검 관련 컬럼 (`notice` 테이블 일부)

| 컬럼 | MAINTENANCE에서의 의미 |
|---|---|
| `type` | `MAINTENANCE` 고정 |
| `maintenance_start_date` | 점검 시작 시각(필수), 그 외 타입은 항상 null |
| `expire_date` | 점검 종료 시각(공통 컬럼 재사용) |
| `notice_target_platform` | 차단 대상(`IOS`/`ANDROID`/`ALL`), 자식 테이블 |
| `app_version_id` | 공통 FK(이 공지를 보려면 앱이 최소 이 버전 이상 — 점검 차단 로직과는 무관) |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `notice/NoticeType.java` | `MAINTENANCE` 타입 |
| `notice/Notice.java` | `maintenanceStartDate` 컬럼, `appVersion` FK |
| `notice/repository/NoticeAdvanceRepository.java` | `findCurrentOrUpcomingMaintenance`(QueryDSL, 캐시 미스 시 조회) |
| `notice/service/MaintenanceCacheService.java` | 플랫폼별 점검 로컬(Caffeine) 캐시, 만료 로직 |
| `notice/service/NoticeService.java` | 타입별 검증(`validateTypeSpecificFields`/`validateMaintenanceStartDate`), 등록/수정/삭제 시 캐시 무효화 이벤트 발행 |
| `notice/dto/NoticeCreateRequest.java`, `NoticeUpdateRequest.java` | `maintenanceStartDate`/`targetPlatforms`/`appVersionId` 필드 |
| `security/filter/MaintenanceFilter.java` | 요청 차단 필터, 예외 경로(`EXEMPT_PATTERNS`) |
| `config/web/SecurityConfig.java` | `MaintenanceFilter`를 `LoginFilter` 앞에 등록 |
| `event/event/MaintenanceRedisEvictEvent.java` | 캐시 무효화 outbox 이벤트(payload) |
| `outbox/OutboxEventType.java` (`MAINTENANCE_REDIS_EVICT`), `infra/config/mq/RabbitMqManager.java` | outbox 발행 타입·소비 처리(`maintenanceCacheService.invalidate`) |
| `userlog/domain/DeviceType.java` | `IOS`/`ANDROID`/`WEB` + `ALL` |
| `security/service/DeviceTypeResolver.java` | User-Agent로 요청 플랫폼 판별(필터가 재사용) |
| `appversion/*` | 공고가 공통으로 참조하는 최소 버전(`APP_VERSION_FLOW.md`) |
| `db/changelog/changes/053-add-maintenance-fields-to-notice.sql` | `Notice`에 점검 컬럼 추가(별도 `maintenance` 테이블 생성 changeset 없음) |

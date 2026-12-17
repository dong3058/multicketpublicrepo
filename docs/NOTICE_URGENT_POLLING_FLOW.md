# 긴급 공지 폴링 조회 (Redis 캐시)

> 파일 위치: `docs/NOTICE_URGENT_POLLING_FLOW.md`
> 관련 코드: `com.yeogong.demo.notice.*`, `com.yeogong.demo.redis.service.NoticeRedisService`
> 설계 배경(단일 키 리스트로 캐싱하는 이유, TTL을 가장 이른 만료 시각에 맞추는 이유)은 `NoticeRedisService`/`NoticeService.getActiveUrgentNotices`의 클래스·메서드 주석 참고.
> 등록/수정/삭제 CRUD 자체는 `NOTICE_ADMIN_MANAGEMENT.md`, MAINTENANCE 타입 전용 로컬 캐시(요청 차단)는 `MAINTENANCE_MODE_FLOW.md` 참고.

## 개요

| 항목 | 값 |
|---|---|
| 폴링 대상 타입 | `NoticeService.URGENT_POLL_TYPES` = `APP_UPDATE`/`URGENT`/`MAINTENANCE` |
| 캐시 키 | `notice:urgent` 단일 키 — 대상 전체를 JSON 배열 하나로 저장(플랫폼별로 키를 나누지 않음) |
| 캐시 TTL | 담긴 공고 중 가장 이른 `expireDate`까지. 비어 있으면 24시간(`EMPTY_LIST_TTL`) |
| 캐시 쓰기 경쟁 | 캐시 미스 시 write-back은 `SETNX`(`saveUrgentNoticesIfAbsent`) — 동시 미스에도 먼저 쓴 한 건만 반영 |
| 인증 | `/notice/urgent`, `/notice/list` 모두 `SecurityConfig.freePath`/`JwtAuthPathPolicy.FREE_PASS_PATH`에 등록되어 비로그인 호출 가능 |

## 1. 폴링 조회 — `GET /notice/urgent`

```
GET /notice/urgent   [인증 불필요]
        │
        ▼
deviceType = deviceTypeResolver.resolve(request)   ← User-Agent로 WEB/IOS/ANDROID 판별(헤더 없으면 WEB)
        │
        ▼
NoticeService.getActiveUrgentNotices(deviceType)   [@Transactional(readOnly = true)]
        │
        ▼
getActiveUrgentNotices()   ← 플랫폼 구분 없는 "만료 안 된 전체" 캐시 우선 조회
  NoticeRedisService.getUrgentNotices()
    ├─ 히트 → List<NoticeResponse> 그대로 사용 (DB 미접근)
    └─ 미스 → NoticePort.findByTypeInAndExpireDateAfterOrderByCreateDateDesc(URGENT_POLL_TYPES, now)
               (APP_UPDATE/URGENT/MAINTENANCE 중 만료 안 된 것 전부, 최신순)
               → NoticeResponse::from 매핑 → saveUrgentNoticesIfAbsent()로 SETNX write-back
        │
        ▼
결과 리스트를 deviceType 기준으로 필터링(isTargeted, 메모리에서만 수행)
  targetPlatforms.contains(deviceType) 또는 targetPlatforms.contains(ALL)만 통과
        │
        ▼
200 { List<NoticeResponse> }   ← 없으면 빈 배열, 항상 200(204 아님)
```

`NoticeResponse`는 타입과 무관하게 `appVersion`(`AppVersionResponse`, `Notice.appVersion` FK)을 항상 포함한다 — `APP_UPDATE` 공고는 이 값으로 강제 업데이트 최소 버전을 판정하고, 이 응답 하나로 판정이 끝난다.

**관련 컴포넌트**
- `NoticeRedisService` — `notice:urgent` 단일 키에 리스트를 JSON으로 캐싱(`UrgentNoticeCache` out port 구현체)
- `NoticeRedisInitializer` — 앱 기동 시(`ApplicationRunner`) `getActiveUrgentNotices()`를 한 번 호출해 캐시를 미리 채움
- `DeviceTypeResolver` — User-Agent로 요청 플랫폼을 판별(`ios`/`android` 포함 여부만 검사, 그 외 전부 `WEB`)
- `Notice.appVersion` — 공고가 필수로 참조하는 `AppVersion` FK, `NoticeResponse.appVersion`으로 노출됨

## 2. 공고 등록/수정/삭제 — 캐시 무효화

등록/수정/삭제 자체(검증·저장·작성자 기록)는 `NOTICE_ADMIN_MANAGEMENT.md` §1~§3 참고. 아래는 그 흐름이 끝에 남기는 캐시 무효화 부분만 발췌한 것이다.

```
NoticeService.saveNotice / updateNotice / deleteNotice   [같은 트랜잭션 안]
        │
        ▼
저장/수정/삭제 전후 타입 중 하나라도 URGENT_POLL_TYPES(APP_UPDATE/URGENT/MAINTENANCE)?
  └─ Yes → outboxEventPublisher.publish(URGENT_NOTICE_CACHE_EVICT, new UrgentNoticeCacheEvictEvent())
        │
        ▼  (커밋 → CDC → RabbitMQ)
큐 outbox.CACHE (singleMessage=false, 최대 15건 묶음 — MAINTENANCE_REDIS_EVICT/PERFORMANCE_DETAIL_CACHE_EVICT 등과 공용)
        │
        ▼
RabbitMqManager.processByType → case URGENT_NOTICE_CACHE_EVICT
  messages.forEach(m -> noticeRedisService.evictUrgentNotice())
        │
        ▼
NoticeRedisService.evictUrgentNotice() — notice:urgent 키를 무조건 삭제(변경 내용 비교 없이 통째로 비움)
```

다음 폴링 요청이 캐시 미스를 겪고 §1의 DB 폴백 경로로 캐시를 다시 채운다.

**관련 컴포넌트**
- `UrgentNoticeCacheEvictEvent` / `OutboxEventType.URGENT_NOTICE_CACHE_EVICT` — 긴급 공지 캐시 무효화 outbox 이벤트
- `NoticeRedisService.evictUrgentNotice` — 캐시를 무조건 비우는 무효화 메서드(outbox 소비 시점에 호출)
- `OutboxQueue.CACHE` — `URGENT_NOTICE_CACHE_EVICT`가 속한 배치 큐(최대 15건, 재실행해도 결과가 같아 묶음 처리)

## 3. 공지사항 게시판 목록 (일반 사용자) — `GET /notice/list`

```
GET /notice/list  { cursorId }   [인증 불필요]
        │
        ▼
NoticeService.getPublicList(request)   [@Transactional(readOnly = true)]
        │
        ▼
NoticeAdvanceRepository.getPublicList(cursorId)
  notice.id.lt(cursorId == 0 ? MAX_VALUE : cursorId)
  AND notice.memberType.eq(AUDIENCE)   ← CREATOR/MASTER 대상 공고(정산 방법 안내 등)는 제외
  작성자 조인 없음(공개 응답에 작성자 정보 없음)
  orderBy(id.desc()).limit(11)   ← 11번째 존재 여부로 hasNext 판정
  만료(expireDate) 여부와 무관하게 전체 이력 반환(아카이브 역할 겸함)
        │
        ▼
NoticePublicListResponse { items: NoticeResponse[], hasNext }
```

**관련 컴포넌트**
- `NoticeAdvanceRepository.getPublicList` — 공지사항 게시판용 공개 커서 목록 조회, `memberType=AUDIENCE`로 고정 필터링(관리자 목록·폴링·최신 1건 조회는 이 필터가 없음)

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `domain/src/main/java/com/yeogong/demo/notice/NoticeType.java` | `APP_UPDATE`/`URGENT`/`MAINTENANCE` 등 타입, `URGENT_POLL_TYPES` 구성 |
| `domain/src/main/java/com/yeogong/demo/notice/Notice.java` | `expireDate`(전체 타입 필수)/`targetPlatforms`/`memberType` |
| `domain/src/main/java/com/yeogong/demo/notice/repository/NoticeRepository.java` | `findByTypeInAndExpireDateAfterOrderByCreateDateDesc` |
| `domain/src/main/java/com/yeogong/demo/notice/repository/NoticeAdvanceRepository.java` | `getPublicList`(§3) — `getList`(관리자용)는 `NOTICE_ADMIN_MANAGEMENT.md` 참고 |
| `domain/src/main/java/com/yeogong/demo/notice/service/NoticeService.java` | `getActiveUrgentNotices`(§1)·캐시 무효화 발행(§2)·`getPublicList`(§3) |
| `domain/src/main/java/com/yeogong/demo/notice/port/UrgentNoticeCache.java` | 긴급 공지 캐시 out port |
| `app/src/main/java/com/yeogong/demo/notice/controller/NoticeController.java` | `GET /notice/urgent`, `GET /notice/list` |
| `domain/src/main/java/com/yeogong/demo/notice/dto/NoticeResponse.java`, `NoticePublicListResponse.java`, `NoticePublicListRequest.java` | 공개 응답/요청 DTO |
| `infra/src/main/java/com/yeogong/demo/redis/service/NoticeRedisService.java` | `notice:urgent` 리스트 캐시 조회/저장/무효화(`UrgentNoticeCache` 구현체) |
| `app/src/main/java/com/yeogong/demo/notice/redis/NoticeRedisInitializer.java` | 기동 시 캐시 워밍업(`ApplicationRunner`) |
| `domain/src/main/java/com/yeogong/demo/security/service/DeviceTypeResolver.java` | User-Agent → `DeviceType`(WEB/IOS/ANDROID) 판별 |
| `domain/src/main/java/com/yeogong/demo/userlog/domain/DeviceType.java` | `IOS`/`ANDROID`/`WEB`/`ALL`(`ALL`은 타겟팅 전용, 판별 결과로는 안 나옴) |
| `domain/src/main/java/com/yeogong/demo/outbox/OutboxEventType.java` | `URGENT_NOTICE_CACHE_EVICT` |
| `infra/src/main/java/com/yeogong/demo/config/mq/OutboxQueue.java` | `URGENT_NOTICE_CACHE_EVICT`가 속한 `CACHE` 큐 배정 |
| `infra/src/main/java/com/yeogong/demo/config/mq/RabbitMqManager.java` | `URGENT_NOTICE_CACHE_EVICT` 소비(§2) |
| `app/src/main/java/com/yeogong/demo/config/web/SecurityConfig.java` (`freePath`), `domain/src/main/java/com/yeogong/demo/security/filter/JwtAuthPathPolicy.java` (`FREE_PASS_PATH`) | `/notice/urgent`, `/notice/list` 인증 우회 |
| `db/changelog/changes/046-add-notice-expire-date.sql`, `051-add-notice-title-writer-update-policy-target-platform.sql`, `053-add-maintenance-fields-to-notice.sql`, `072-notice-member-type-and-app-version.sql` | `expire_date`/`notice_target_platform`/`member_type` 스키마 변경(상세는 `NOTICE_ADMIN_MANAGEMENT.md`) |

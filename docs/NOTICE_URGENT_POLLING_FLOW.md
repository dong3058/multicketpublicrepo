# 긴급 공지 폴링 조회 (Redis 캐시)

> 파일 위치: `docs/NOTICE_URGENT_POLLING_FLOW.md`
> 설계 배경과 변경 이력(단일 키→리스트 키로 바뀐 이유, 플랫폼 필터링을 추가한 이유,
> `updatePolicy`/`targetPlatforms` 도입 이유)은 문서가 아니라 `NoticeRedisService`/
> `NoticeService.getActiveUrgentNotices`/`Notice`의 클래스·메서드 주석 참고.

## 1. 폴링 조회 — `GET /notice/urgent`

```
GET /notice/urgent   [인증 불필요]
        │
        ▼
deviceType = deviceTypeResolver.resolve(request)   ← User-Agent로 WEB/IOS/ANDROID 판별
        │
        ▼
NoticeService.getActiveUrgentNotices(deviceType)
        │
        ▼
getActiveUrgentNotices()   ← 캐시 우선 조회
  NoticeRedisService.getUrgentNotices()
    ├─ 히트 → List<NoticeResponse> 그대로 사용 (DB 미접근)
    └─ 미스 → noticeRepository.findByTypeInAndExpireDateAfterOrderByCreateDateDesc(URGENT_POLL_TYPES, now)
               (APP_UPDATE/URGENT/MAINTENANCE 중 만료 안 된 것 전부)
               → saveUrgentNoticesIfAbsent()로 SETNX write-back
        │
        ▼
결과 리스트를 deviceType 기준으로 필터링(isTargeted)
  targetPlatforms.contains(deviceType) 또는 targetPlatforms.contains(ALL)만 통과
        │
        ▼
200 { List<NoticeResponse> }   ← 없으면 빈 배열, 항상 200(204 아님)
```

`NoticeResponse`는 타입과 무관하게 `appVersion`(`AppVersionResponse`, `Notice.appVersion` FK로부터)을
항상 포함한다 — `APP_UPDATE` 공고는 이 값으로 강제 업데이트에 필요한 최소 버전을 판정할 수 있고,
`/notice/urgent` 응답 하나로 판정이 끝난다(`APP_VERSION_FLOW.md` 참고).

**관련 컴포넌트**
- `NoticeRedisService` — `notice:urgent` 단일 키에 리스트를 JSON으로 캐싱
- `NoticeRedisInitializer` — 앱 기동 시 캐시를 미리 채우는 `ApplicationRunner`
- `DeviceTypeResolver` — User-Agent로 요청 플랫폼을 판별
- `Notice.appVersion` — 공고가 필수로 참조하는 `AppVersion` FK, `NoticeResponse.appVersion`으로 노출됨
  (`APP_VERSION_FLOW.md` 참고)

---

## 2. 공고 등록/수정/삭제 — 캐시 무효화

```
POST /admin/notice  { type, expireDate, targetPlatforms, updatePolicy?, appVersionId }
        │
        ▼
NoticeService.saveNotice(request)
        │
        ▼
validateTypeSpecificFields()   ← 타입별 updatePolicy/targetPlatforms 필수·금지 검증
        │
        ▼
Notice 저장
        │
        ▼
저장된 타입이 URGENT_POLL_TYPES(APP_UPDATE/URGENT/MAINTENANCE)? → Yes면 URGENT_NOTICE_CACHE_EVICT outbox 적재


PATCH /admin/notice/{id}  { ... }             DELETE /admin/notice/{id}
        │                                              │
        ▼                                              ▼
NoticeService.updateNotice(id, request)       NoticeService.deleteNotice(id)
        │                                              │
        ▼                                              ▼
Notice.update(...) — in-place mutate           noticeRepository.delete(notice) — 하드 삭제
        │                                              │
        ▼                                              ▼
수정 전/후 타입 중 하나라도                      삭제 전 타입이
URGENT_POLL_TYPES면 → URGENT_NOTICE_CACHE_EVICT   URGENT_POLL_TYPES면 → URGENT_NOTICE_CACHE_EVICT
        │                                              │
        └──────────────────────┬───────────────────────┘
                               ▼  (커밋 → CDC → RabbitMQ outboxEventQueue)
            RabbitMqManager.processByType → case URGENT_NOTICE_CACHE_EVICT
                               │
                               ▼
            NoticeRedisService.evictUrgentNotice()
```

**관련 컴포넌트**
- `NoticeService.validateTypeSpecificFields` — 타입별 `updatePolicy`/`targetPlatforms` 필수/금지 검증
- `UrgentNoticeCacheEvictEvent` / `OutboxEventType.URGENT_NOTICE_CACHE_EVICT` — 긴급 공지 캐시 무효화 outbox 이벤트
- `NoticeRedisService.evictUrgentNotice` — `notice:urgent` 캐시를 무조건 비우는 무효화 메서드(outbox 소비 시점에 호출)

---

## 3. 공지사항 게시판 목록 (일반 사용자) — `GET /notice/list`

```
GET /notice/list  { cursorId }   [인증 불필요]
        │
        ▼
NoticeAdvanceRepository.getPublicList(cursorId)
  작성자 조인 없음, id 내림차순 커서 + 11건 조회(hasNext 판정용 +1)
  만료 여부와 무관하게 전체 이력 반환(아카이브 역할 겸함)
        │
        ▼
NoticePublicListResponse { items: NoticeResponse[], hasNext }
```

**관련 컴포넌트**
- `NoticeAdvanceRepository.getPublicList` — 공지사항 게시판용 공개 커서 목록 조회

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `notice/NoticeType.java` | `APP_UPDATE`/`URGENT`/`MAINTENANCE` 등 타입 |
| `notice/Notice.java` | `expireDate`(전체 타입 필수)/`updatePolicy`/`targetPlatforms` |
| `notice/NoticeRepository.java` | `findByTypeInAndExpireDateAfterOrderByCreateDateDesc` |
| `notice/repository/NoticeAdvanceRepository.java` | `getList`(관리자용)/`getPublicList`(공개용) |
| `notice/NoticeService.java` | 폴링 조회·등록/수정/삭제·캐시 무효화·플랫폼 필터링 |
| `notice/NoticeController.java` | `GET /notice/urgent`, `GET /notice/list` |
| `notice/dto/NoticeCreateRequest.java`, `NoticeUpdateRequest.java`, `NoticeResponse.java`, `NoticePublicListResponse.java` | 요청/응답 DTO |
| `redis/NoticeRedisService.java` | `notice:urgent` 리스트 캐시 조회/저장/무효화 |
| `NoticeRedisInitializer.java` | 기동 시 캐시 워밍업 |
| `admin/AdminController.java` | 공고 등록/수정/삭제 API |
| `config/SecurityConfig.java`, `security/filter/JwtAuthPathPolicy.java` | `/notice/urgent`, `/notice/list` 인증 우회 |
| `db/changelog/changes/046-add-notice-expire-date.sql`, `051-add-notice-title-writer-update-policy-target-platform.sql` | 스키마 변경 |

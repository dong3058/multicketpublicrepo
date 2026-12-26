# 엔티티 삭제 연쇄(Cascade) 관계

> 파일 위치: `docs/ENTITY_DELETE_CASCADE.md`
> 설계 이유(왜 Performance 정리를 outbox/MQ로 비동기 분리했는지, 왜 fail-fast인지 등)는 문서가 아니라
> `MemberService.delete`/`PerformanceUpdateService.closePerformancesByMember`/
> `RabbitMqManager.processMemberEvent`의 클래스·메서드 주석 참고.
> member가 FK로 참조되는 테이블 목록 자체는 [`MEMBER_LINKED_TABLES.md`](MEMBER_LINKED_TABLES.md) 참고.

## 개요

| 항목 | 값 |
|---|---|
| Member 탈퇴 | member row까지 **hard delete**(예외적) |
| Performance 삭제 | `deleted` 플래그만 바꾸는 **soft delete** |
| cascade/orphanRemoval 발동 조건 | 부모를 실제 `remove()`하거나 컬렉션에서 자식을 제거했을 때뿐 — soft delete(`deleted=true`)는 저절로 발동 안 됨 → 애플리케이션 코드가 자식의 `deleted`를 직접 갱신 |
| 예외(hard-delete 컬렉션) | `GenreAssociation`/`CrewInfo` — 이력 가치 없음, `deleted` 컬럼 없이 `cascade=ALL, orphanRemoval=true` + `clear()` |

## 범례

| 표기 | 의미 |
|---|---|
| ✅ | soft/hard-delete 연쇄 구현됨 |
| 🟢 | 정상 — 이력 데이터라 의도적으로 보존 |
| 🔴 | 정리 로직 없음(갭) — 현재 없음(§4) |

## 1. Member 삭제 — `MemberService.delete()`

```
MemberService.delete()   ← 로그인한 본인만(SecurityContext)
        │
        ▼
MemberWithdrawalEligibilityService.assertWithdrawable(member)
  ├─ 공통: 관람일이 남은(당일 포함) SUCCESS 티켓
  ├─ 창작자: 예매 가능 회차가 열린 공연(오픈런 포함)
  └─ 창작자: 본인 공연에 관람일이 남은 관객 SUCCESS 예매
        막히면 409 + 사유·탈퇴 가능일(마지막 관람일 다음 날)
        │  통과
        ▼  ┌──────────────── @Transactional ────────────────┐
MemberStatusTransitionService.transition(member, DELETE)   ← FSM
member.clearGenreAssociations()                             — hard delete
businessAuthPort.findAllByMemberId(...).forEach(softDelete)
  markPartnerWithdrawn = !isEmpty                            — 이벤트에 실어 보냄
MemberWithdrawalCleanupService.deletePersonalData(memberId)  — hard delete
  Favorite / Block / MemberConsent / PerformanceDraft
  본인이 쓴 Inquiry / Report
OutboxEventPublisher.publish(MEMBER_DELETE, UserDelEvent(memberId, markPartnerWithdrawn))
        └───────────────────────────────────────────────────┘
        │  (커밋 후 CDC → RabbitMQ, OUTBOX_CDC_FLOW_DEV.md 참고)
        ▼
RabbitMqManager.processByType()  case MEMBER_DELETE → processMemberEvent(DELETE)
        │
        ├─▶ PerformanceUpdateService.closePerformancesByMember(memberId)   [§1-1, fail-fast]
        ├─▶ redisUserInfoService.logOutAllDevices(memberId)                — 전 기기 세션(fcm 바인딩 포함) 삭제
        ├─▶ MemberOAuthUnlinkService.unlink(memberId)                     — 일시 실패만 예외(재시도)
        ├─▶ (markPartnerWithdrawn) PlatformPartnerClientService.markPartnerWithdrawn(memberId)
        │     이니시스 파트너는 삭제 안 함 — 상호명에 "[탈퇴회원] " 붙여 UPD 재등록
        └─▶ MemberWithdrawalCleanupService.purgeMember(memberId)          ← 맨 마지막
              없음 → 끝(재시도) / DELETED 아님 → 경고 후 skip
              / deletePersonalData 재실행 → BusinessAuth hard delete → Member row hard delete
```

순서 고정 이유: unlink·파트너 탈퇴 표시가 member/계좌 인증 row를 다시 읽어야 해서 `purgeMember`보다 반드시 먼저다.

### §1-1. `closePerformancesByMember(memberId)` — 공연별 독립 트랜잭션 fail-fast

```
performancePort.findIdsByMemberId(memberId)
        │
        ▼ (performanceId 마다, self-invoke로 건별 @Transactional)
self.closeForWithdrawal(performanceId)
  이미 deleted → 멱등 종료
  performance.updateDeleted()
  ticketDatePort / favoritePort / blockPort . softDeleteAllByPerformanceId(performanceId)
  (이미지·출연진·장르·티켓 종류·할인·시즌은 보존 — 관객 주문이 계속 끌어옴)
        │
        ▼ 1건이라도 예외 → 로그 남기고 즉시 재throw, 남은 공연은 시도 안 함
        ▼ 전부 성공
AutoCompleteRedisService.removeAll(전체 performanceId)     ← 자동완성 Redis 일괄 삭제
PerformanceDetailCacheService.invalidateAll(전체 performanceId) ← 상세 L1 캐시 일괄 무효화
```

| 자식 엔티티 | FK | 처리 | 상태 |
|---|---|---|---|
| `GenreAssociation`(관심 장르) | `member_id` | `clearGenreAssociations()` → orphanRemoval hard delete | ✅ |
| `Favorite`/`Block`/`MemberConsent`/`PerformanceDraft` | `member_id` | `deletePersonalData()` hard delete | ✅ |
| `Inquiry`(본인 작성)/`Report`(본인 작성) | `member_id` | `deletePersonalData()` hard delete | ✅ |
| `BusinessAuth` | `member_id`(FK 컬럼만) | 요청 시 soft-delete → `purgeMember()`에서 hard delete | ✅ |
| `Member` 자신 | — | `purgeMember()` hard delete | ✅ |
| `FcmToken` | 없음(058에서 컬럼 drop) | `logOutAllDevices`가 세션 리스트 삭제로 함께 정리 | 🟢 |
| OAuth 연동 | — | `MemberOAuthUnlinkService.unlink()` | ✅ |
| 이니시스 파트너 | — | `markPartnerWithdrawn==true`일 때만 탈퇴 표시(UPD), 실제 삭제는 관리자 수동 | ✅(조건부) |
| `Performance`(등록 공연) | `member_id`(FK 없음) | §1-1 — 삭제 표시 + 일정/찜/차단만 soft-delete | ✅ |
| `Order`/`Settlement` | `member_id`(FK 없음) | 없음 — 값만 보존, 미지급 정산도 기존 지급요청으로 지급 | 🟢 |
| `Inquiry.responder`/`Report.handledBy`/`Notice.writer`/`Banner.writer` | FK 없음 | 없음 — id 값만 보존 | 🟢 |

**관련 컴포넌트**
- `MemberService.delete` — 탈퇴 가능 검증, FSM 전이, 개인 데이터 즉시 삭제, outbox 적재
- `MemberWithdrawalEligibilityService` — 탈퇴 제한 규칙·탈퇴 가능일 계산
- `MemberWithdrawalCleanupService` — `deletePersonalData`/`purgeMember`
- `RabbitMqManager.processMemberEvent`(`case DELETE`) — 공연 정리 → 로그아웃 → OAuth unlink → 파트너 탈퇴 표시 → member hard delete 순서 비동기 후처리
- `PerformanceUpdateService.closePerformancesByMember` — 건별 독립 트랜잭션 순회, 1건 실패 시 fail-fast
- `MemberFallback` — 회원 row 없는 참조의 기본값 처리
- `OrderRepository.existsByOrderIdAndMemberWithdrawn` — 결제 확정 직전 주문 회원의 탈퇴 여부(DELETED 또는 row 없음) 확인

## 2. Performance 삭제 — `PerformanceUpdateService.deletePerformance()`

삭제된 공연(이 경로와 §1-1 양쪽 모두)은 공개 목록·추천(`AdvancePerformanceRepository`), 공개 상세
(`PerformanceService.getPerformanceDetail` — L1 캐시보다 DB 확인이 먼저), 자동완성(Redis 색인 제거)에서 빠진다.

```
PerformanceUpdateService.deletePerformance(id)
        │
        ▼
performance.isDeleted() → 그대로 리턴(멱등)
        │ 아니오
        ▼
performance.updateDeleted()
OutboxEventPublisher.publish(PERFORMANCE_DETAIL_CACHE_EVICT, ...)   ← 상세조회 L1 캐시 무효화
        │
        ▼
s3Service.bulkDeleteByCdnUrls(posterUrl + detailImageUrls + crewInfo 프로필 이미지)
        │
        ▼
performance.clearCrewInfos() / clearGenreAssociations()   ← orphanRemoval hard delete
        │
        ▼
softDeleteDependents(id)   ← 아래 6개 테이블 soft-delete
```

| 자식 엔티티 | FK | 처리 | 상태 |
|---|---|---|---|
| `PerformanceSeason` | `performance_id` | `softDeleteAllByPerformanceId()` | ✅ |
| `TicketDate`/`TicketInfo`/`Discount` | `season_id`(공연은 시즌을 거쳐 참조, `performance_id` 비정규화 컬럼 없음 — changelog 127) | `softDeleteAllByPerformanceId()`(시즌 id 서브쿼리로 대상 선별) | ✅ |
| `Favorite`/`Block` | 폴리모픽(`ref_id`)/`performance_id` | `softDeleteAllByPerformanceId()` | ✅ |
| `CrewInfo` | `performance_id`, `cascade=ALL, orphanRemoval=true` | S3 이미지 삭제 후 `clearCrewInfos()` | ✅ |
| `GenreAssociation`(공연 장르) | `performance_id`, `cascade=ALL, orphanRemoval=true` | `clearGenreAssociations()` | ✅ |
| `Order` | `performance_id` | 없음 | 🟢 결제 이력 보존 |
| `Inquiry` | `inquiryRefId`(느슨한 참조, FK 아님) | 없음 | 🟢 문의 이력 보존 |

차이점(§1-1 vs §2): 회원 탈퇴 경로는 `TicketInfo`/`Discount`/`PerformanceSeason`을 건드리지 않는다 — 관객의 지난 예매 내역이 그 값을 계속 참조하기 때문. 직접 삭제(§2)는 6개 테이블 전부 soft-delete한다.

**관련 컴포넌트**
- `PerformanceUpdateService.deletePerformance` — S3 이미지 삭제 + hard/soft-delete 오케스트레이션, `isDeleted` 체크로 멱등
- `PerformanceUpdateService.softDeleteDependents` — 6개 하위 테이블 soft-delete 일괄 호출

## 3. 그 외 관계 (참고)

| 부모 | 자식 | 관계 | 상태 |
|---|---|---|---|
| `GenreEntity`(장르 마스터) | `GenreAssociation` | FK NOT NULL, optional=false | 🟢 삭제 기능 없음(시드 데이터) |
| `Order` | `TicketPurChaseLog` | FK, 스냅샷 값만 저장 | 🟢 이력 |
| `Order` | `OrderMemberSnapshot` | `@OneToOne`, 스냅샷 | 🟢 이력 |
| `TicketDate` | `Order`(`ticket_date_id`) | FK | 🟢 결제 이력 보존 |

## 4. 남은 갭

🔴 없음. 과거 갭(공연 삭제 개별 실패 시 계속 진행, RabbitMQ 다운 시 이벤트 유실)은 각각 fail-fast 전환과 Outbox 패턴 도입으로 해결 — 근거는 `PerformanceUpdateService.closePerformancesByMember`/`MemberService.delete` 주석, [`OUTBOX_CDC_FLOW_DEV.md`](OUTBOX_CDC_FLOW_DEV.md).

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `member/service/MemberService.java` | `delete()`, `getWithdrawalEligibility()` |
| `member/service/MemberWithdrawalEligibilityService.java` | 탈퇴 제한 규칙 `check()`, `assertWithdrawable()` |
| `member/service/MemberWithdrawalCleanupService.java` | `deletePersonalData()`, `purgeMember()` |
| `member/domain/MemberFallback.java` | 탈퇴 회원 참조 기본값·`isWithdrawn()` 처리 |
| `member/service/MemberOAuthUnlinkService.java` | OAuth provider 연동 해제 |
| `payment/service/PlatformPartnerClientService.java` | 이니시스 파트너 탈퇴 표시(UPD 재등록) |
| `performance/service/PerformanceUpdateService.java` | `deletePerformance()`, `softDeleteDependents()`, `closeForWithdrawal()`, `closePerformancesByMember()` |
| `config/mq/RabbitMqManager.java` | `processByType`(`case MEMBER_DELETE`), `processMemberEvent` |
| `member/event/MemberMqEvent.java` | MQ 내부 전달용 이벤트(`type`, `memberId`, `markPartnerWithdrawn`) |
| `event/event/UserDelEvent.java` | outbox payload(`memberId`, `markPartnerWithdrawn`) |
| `db/changelog/changes/022-add-deleted-flag-for-performance-dependents.sql` | 공연 하위 테이블 `deleted` 컬럼 추가 |
| `db/changelog/changes/089-drop-member-fk-for-withdrawal.sql` | 보존 테이블·관리자 참조의 member FK 제거 |
| `db/changelog/changes/090-purge-legacy-deleted-members.sql` | 하드 삭제 전환 이전 DELETED 잔존 회원 일괄 정리 |
| `db/changelog/changes/129-drop-ticket-tables-performance-id.sql` | `ticket_date`/`ticket_info`/`discount`의 `performance_id` 컬럼 삭제 — `softDeleteAllByPerformanceId()`는 시즌 id 서브쿼리로 대체 |
| `docs/PLAN_OAUTH_REFRESH_TOKEN_UNLINK.md`, `docs/LOGIN_FLOW_DEV.md` | OAuth unlink 설계 배경 |
| `docs/MEMBER_LINKED_TABLES.md` | member FK 테이블 전체 목록 |

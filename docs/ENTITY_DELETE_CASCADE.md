# 엔티티 삭제 연쇄(Cascade) 관계 정리

> 파일 위치: `docs/ENTITY_DELETE_CASCADE.md`
> 회원(Member) 탈퇴, 공연(Performance) 삭제 시 연관 엔티티가 실제로 어떻게 되는지를 코드 기준으로
> 정리한 문서. 설계 배경(왜 Performance 정리를 outbox/MQ로 비동기 분리했는지, 왜 fail-fast인지 등)은
> 문서가 아니라 `MemberService.delete`/`PerformanceUpdateService.closePerformancesByMember`/
> `RabbitMqManager.processMemberEvent`의 클래스·메서드 주석 참고.

> 회원 탈퇴는 예외적으로 member row까지 **hard delete**한다(§1). 그 외에는 대부분 **soft delete**(`deleted` 플래그)를 쓰며, JPA `cascade`/`orphanRemoval`은
> "부모를 실제로 `remove()`하거나 컬렉션에서 자식을 제거했을 때"만 발동한다. 회원 탈퇴/공연 삭제는
> `deleted=true` 플래그만 바꾸는 방식이라 cascade/orphanRemoval이 저절로 발동하지 않으므로,
> `MemberService.delete()`/`PerformanceUpdateService.deletePerformance()`가 하위 엔티티의 `deleted`를
> 애플리케이션 코드로 직접 갱신한다. 예외적으로 `GenreAssociation`/`CrewInfo`는 이력 가치가 없는 단순
> 데이터라 `deleted` 컬럼 없이 기존 `cascade=ALL, orphanRemoval=true`로 컬렉션을 `clear()`해 실제
> **hard-delete**한다.

## 범례

| 표기 | 의미 |
|---|---|
| 🟢 정상 (의도된 보존) | 이력 데이터라서 부모가 삭제돼도 남아있는 게 맞음 |
| ✅ soft-delete 연쇄 구현됨 | 부모 삭제 시 애플리케이션 코드가 자식의 `deleted`를 함께 갱신 |
| ✅(hard) cascade 연쇄 구현됨 | `deleted` 컬럼 없이 JPA `orphanRemoval`로 실제 행을 제거 |
| 🔴 정리 로직 없음(갭) | FK만 있고 부모 삭제 시 자식을 정리하는 코드가 전혀 없음 → 고아 데이터화 |

---

## 1. Member 삭제 — `MemberService.delete()`

```
MemberService.delete()   ← 로그인한 본인만 (SecurityContext)
        │
        ▼
MemberWithdrawalEligibilityService.assertWithdrawable()   ← 막히면 409 + 사유·탈퇴 가능일
  ├─ 공통: 관람일이 남은(당일 포함) SUCCESS 티켓
  ├─ 창작자: 예매 가능 회차가 열린 공연(오픈런 포함, 마지막 회차 다음 날부터 탈퇴 가능)
  └─ 창작자: 본인 공연에 관람일이 남은 관객 SUCCESS 예매
     (탈퇴 버튼은 항상 노출 — 별도 확인 API 없이 이 409 응답으로 사유를 안내)
        │
        ▼
MemberStatusTransitionService.transition(member, DELETE)   ← FSM, MEMBER_STATUS_FSM.md 참고
        │
        ▼  [이하 전부 같은 트랜잭션]
member.clearGenreAssociations()                — hard-delete
businessAuthRepository.findAllByMemberId → forEach(BusinessAuth::softDelete)
                                            (markPartnerWithdrawn = !isEmpty, 이 값을 이벤트에 실어 보냄)
MemberWithdrawalCleanupService.deletePersonalData(memberId)   — 전부 hard-delete
  ├─ Favorite / Block / MemberConsent / PerformanceDraft
  └─ 본인이 쓴 Inquiry / Report
        │
        ▼
OutboxEventPublisher.publish(MEMBER_DELETE, UserDelEvent(memberId, markPartnerWithdrawn))
        │
        ▼ (커밋 후 CDC → RabbitMQ, OUTBOX_CDC_FLOW_DEV.md 참고)
RabbitMqManager.processByType() → case MEMBER_DELETE → processMemberEvent(DELETE)
        │
        ├─▶ PerformanceUpdateService.closePerformancesByMember()   ← 공연별 closeForWithdrawal, fail-fast
        │     ├─ 공연별: performance.deleted=true, 일정·찜·차단 soft-delete
        │     │          이미지·출연진·장르·티켓 종류·할인은 남김(관객 예매 내역이 주문으로 끌어옴)
        │     └─ 전부 끝난 뒤 한 번에(이미 삭제된 공연 포함 회원 공연 id 전체):
        │          AutoCompleteRedisService.removeAll()          ← 자동완성 Redis 일괄 삭제
        │          PerformanceDetailCacheService.invalidateAll() ← 공개 상세 L1 일괄 무효화
        ├─▶ redisUserInfoService.logOutAllDevices(memberId)         ← 전 기기 세션 삭제(fcm 바인딩도 함께 사라짐)
        ├─▶ MemberOAuthUnlinkService.unlink(memberId)              ← 일시 실패만 예외 → 이벤트 재시도
        ├─▶ (markPartnerWithdrawn) PlatformPartnerClientService.markPartnerWithdrawn(memberId)
        │     ← 이니시스 파트너를 삭제하지 않고 상호명에 "[탈퇴회원] "을 붙여 UPD 재등록
        └─▶ MemberWithdrawalCleanupService.purgeMember(memberId)   ← 맨 마지막
              ├─ 이미 없음 → 그대로 끝(재시도)
              ├─ DELETED 아님 → 경고 로그 후 건너뜀
              └─ deletePersonalData 재실행 → BusinessAuth hard-delete → Member row hard-delete
```

| 자식 엔티티 | FK | 실제 정리 로직 | 상태 |
|---|---|---|---|
| `GenreAssociation` (관심 장르) | `member_id` | `clearGenreAssociations()` → orphanRemoval hard-delete | ✅(hard) |
| `Favorite` / `Block` / `MemberConsent` / `PerformanceDraft` | `member_id` | `deletePersonalData()` | ✅(hard) |
| `Inquiry` (본인이 쓴 문의) / `Report` (본인이 쓴 신고) | `member_id` | `deletePersonalData()` | ✅(hard) |
| `BusinessAuth` (사업자 인증) | `member_id`(FK 컬럼만, JPA 연관관계 없음) | 요청 시 soft-delete, `purgeMember()`에서 hard-delete | ✅(hard, MQ 비동기) |
| `Member` 자신 | — | `purgeMember()` | ✅(hard, MQ 비동기) |
| `FcmToken` (푸시 토큰) | 없음 — `member_id` 컬럼 자체가 삭제됨([`FCM_TOKEN_SESSION_DEV.md`](FCM_TOKEN_SESSION_DEV.md)) | DB 정리 불필요 — fcm 바인딩은 Redis 세션 JSON에만 있어 `logOutAllDevices`가 세션 리스트를 지우면 함께 사라짐 | 🟢 |
| OAuth provider 연동 해제 | — | `MemberOAuthUnlinkService.unlink()` — `purgeMember` 전에 호출(저장된 토큰 사용) | ✅ (MQ 비동기) |
| KG이니시스 파트너 | — | `markPartnerWithdrawn==true`일 때만 `PlatformPartnerClientService.markPartnerWithdrawn()` — 삭제(DEL) 대신 탈퇴 표시를 붙여 UPD 재등록. 실제 삭제는 관리자가 이니시스 관리자 화면에서 | ✅ (MQ 비동기, 조건부) |
| `Performance` (내가 등록한 공연) | `member_id`(FK 없음) | `closePerformancesByMember()` → 삭제 표시 + 일정·찜·차단 soft-delete + Redis/L1 캐시 정리. 이미지·출연진·장르·티켓 종류·할인은 남김. 공개 목록·추천·상세·자동완성에서 빠지고 관객 본인 주문 조회로만 보임. 아직 안 만들어진 정산은 누락됨([`PLAN_WITHDRAWN_CREATOR_SETTLEMENT.md`](PLAN_WITHDRAWN_CREATOR_SETTLEMENT.md)) | ✅ (MQ 비동기) |
| Redis 세션 로그아웃 | — | `redisUserInfoService.logOutAllDevices()` | ✅ (MQ 비동기) |
| `Order` / `Settlement` | `member_id`(FK 없음) | 없음 — member_id 값만 남음. 미지급 정산도 기존 PG 지급요청으로 지급([`SETTLEMENT_FLOW.md`](SETTLEMENT_FLOW.md)) | 🟢 (결제·정산 이력 보존) |
| `Inquiry.responder` / `Report.handledBy` / `Notice.writer` / `Banner.writer` (관리자 참조) | FK 없음 | 없음 — id 값만 남음 | 🟢 |

회원이 사라진 행을 조회할 때는 `MemberFallback`이 닉네임 `"탈퇴한 회원"`, 연락처 null로 채운다. 예매자
명단 쿼리(`OrderAdvanceRepositoryImpl`)는 회원 값 → 주문의 예매자 컬럼 → 기본값 순으로 채운다.

**관련 컴포넌트**
- `MemberService.delete` — 탈퇴 가능 여부 검증, FSM 전이, 개인 데이터 즉시 삭제, outbox 적재
- `MemberWithdrawalEligibilityService` — 탈퇴 제한 규칙과 사유별 탈퇴 가능일(마지막 관람일 다음 날) 계산
- `MemberWithdrawalCleanupService` — 개인 데이터 삭제(`deletePersonalData`)와 member row 하드 삭제(`purgeMember`)
- `RabbitMqManager.processMemberEvent`(`case DELETE`) — 공연 정리→Redis 로그아웃→OAuth unlink→이니시스 파트너 탈퇴 표시→member 하드 삭제 순서로 비동기 후처리(순서·재시도 근거는 메서드 주석)
- `PerformanceUpdateService.closePerformancesByMember` — 회원의 공연을 건별 독립 트랜잭션으로 순회하며 삭제 표시(`closeForWithdrawal`), 1건 실패 시 fail-fast
- `MemberFallback` — 회원 row가 없는 참조를 표시할 때의 기본값 처리
- `OrderRepository.existsByOrderIdAndMemberWithdrawn` — 결제 확정 직전 주문 회원의 탈퇴 여부(DELETED 또는 row 없음) 확인

---

## 2. Performance 삭제 — `PerformanceUpdateService.deletePerformance()`

삭제된 공연(이 절의 직접 삭제와 §1의 탈퇴 정리 모두)은 공개 목록·추천(`AdvancePerformanceRepository`), 공개 상세
(`PerformanceService.getPerformanceDetail` — L1 캐시보다 먼저 DB로 확인), 자동완성(Redis 색인 제거)에서 조회되지 않는다.

```
PerformanceUpdateService.deletePerformance(id)
        │
        ▼
performance.isDeleted() ? → 그대로 리턴(멱등)
        │  아니오
        ▼
performance.updateDeleted()
        │
        ▼
OutboxEventPublisher.publish(PERFORMANCE_DETAIL_CACHE_EVICT, ...)   ← 상세조회 L1 캐시 무효화
        │
        ▼
s3Service.bulkDeleteByCdnUrls(posterUrl + detailImageUrls + crewInfo 프로필 이미지)
        │
        ▼
performance.clearCrewInfos() / clearGenreAssociations()   ← orphanRemoval hard-delete
        │
        ▼
softDeleteDependents(id)   ← 아래 6개 테이블 soft-delete
```

| 자식 엔티티 | FK | 실제 정리 로직 | 상태 |
|---|---|---|---|
| `PerformanceSeason` / `TicketDate` / `TicketInfo` / `Discount` | `performance_id` | `softDeleteAllByPerformanceId()` | ✅ |
| `Favorite` / `Block` | 폴리모픽 참조(`ref_id`) / `performance_id` | `softDeleteAllByPerformanceId()` | ✅ |
| `CrewInfo` | `performance_id`, `cascade=ALL, orphanRemoval=true` | 이미지 S3 삭제 후 `clearCrewInfos()` | ✅(hard) |
| `GenreAssociation` (공연 장르) | `performance_id`, `cascade=ALL, orphanRemoval=true` | `clearGenreAssociations()` | ✅(hard) |
| `Order` | `performance_id` | 없음 | 🟢 (결제 이력 보존) |
| `Inquiry` | `inquiryRefId`(느슨한 참조, FK 아님) | 없음 | 🟢 (문의 이력 보존) |

**관련 컴포넌트**
- `PerformanceUpdateService.deletePerformance` — S3 이미지 삭제 + hard/soft-delete 전체 오케스트레이션, `isDeleted` 체크로 멱등
- `PerformanceUpdateService.softDeleteDependents` — 6개 하위 테이블 soft-delete 일괄 호출

---

## 3. 그 외 관계 (참고)

| 부모 | 자식 | 관계 | 상태 |
|---|---|---|---|
| `GenreEntity` (장르 마스터) | `GenreAssociation` | FK NOT NULL, optional=false | 🟢 장르 마스터는 삭제 기능 자체가 없음(시드 데이터) |
| `Order` | `TicketPurChaseLog` | FK, 스냅샷 값만 저장 | 🟢 이력 |
| `Order` | `OrderMemberSnapshot` | `@OneToOne`, 스냅샷 | 🟢 이력 |
| `TicketDate` | `Order`(`ticket_date_id`) | FK | 🟢 결제 이력 보존 |

---

## 4. 남은 갭

현재 알려진 정리 로직 갭(🔴)은 없다. 과거 갭이었던 항목(공연 삭제 개별 실패 시 계속 진행하던 문제, RabbitMQ
다운 시 이벤트 유실 가능성)은 각각 fail-fast 전환과 Outbox 패턴 도입으로 해결됐다 — 근거는
`PerformanceUpdateService.closePerformancesByMember`/`MemberService.delete` 주석,
[`OUTBOX_CDC_FLOW_DEV.md`](OUTBOX_CDC_FLOW_DEV.md) 참고.

## 5. 관련 마이그레이션 / 코드

| 파일 | 역할 |
|---|---|
| `db/changelog/changes/022-add-deleted-flag-for-performance-dependents.sql` | `open_run_schedule`/`ticket_date`/`ticket_info`/`ticket_info_change`/`discount_change`/`amount_change`/`open_run_schedule_change`에 `deleted` 컬럼 추가 |
| `member/service/MemberService.java` | `delete()`, `getWithdrawalEligibility()` |
| `member/service/MemberWithdrawalEligibilityService.java` | 탈퇴 제한 규칙 `check()`, `assertWithdrawable()` |
| `member/service/MemberWithdrawalCleanupService.java` | `deletePersonalData()`, `purgeMember()` |
| `db/changelog/changes/090-purge-legacy-deleted-members.sql` | 하드 삭제 전환 이전에 DELETED로 남은 회원 일괄 정리 |
| `member/domain/MemberFallback.java` | 탈퇴 회원 참조 기본값 처리 |
| `db/changelog/changes/089-drop-member-fk-for-withdrawal.sql` | 보존 테이블·관리자 참조의 member FK 제거 |
| `member/service/MemberOAuthUnlinkService.java` | OAuth provider 연동 해제 |
| `payment/service/PlatformPartnerClientService.java` | PortOne 파트너 아카이브 |
| `performance/service/PerformanceUpdateService.java` | `deletePerformance()`, `softDeleteDependents()`, `closeForWithdrawal()`, `closePerformancesByMember()` |
| `config/RabbitMqManager.java` | `processByType`(`case MEMBER_DELETE`), `processMemberEvent` |
| `event/event/UserDelEvent.java` | outbox payload(`memberId`, `markPartnerWithdrawn` — 옛 이름 `archivePartner`도 읽음) |
| `docs/PLAN_OAUTH_REFRESH_TOKEN_UNLINK.md`, `docs/LOGIN_FLOW_DEV.md` | OAuth unlink 설계 배경 |

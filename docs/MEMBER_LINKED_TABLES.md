# 회원(Member) 연관 테이블 목록

> 파일 위치: `docs/MEMBER_LINKED_TABLES.md`
> 탈퇴 처리 흐름 자체(연쇄 순서·MQ 후처리)는 [`ENTITY_DELETE_CASCADE.md`](ENTITY_DELETE_CASCADE.md) §1 참고.
> 이 문서는 "어느 테이블이 `member_id`를 들고 있고, 탈퇴 시 각각 어떻게 되는가"만 정리한다.

## 개요

| 항목 | 값 |
|---|---|
| 탈퇴 시 member row 처리 | hard delete (`MemberWithdrawalCleanupService.purgeMember`, MQ 후처리 마지막 단계) |
| FK 있는 테이블 | 탈퇴 요청 트랜잭션 안에서 즉시 hard delete (`genre_association` 제외는 전부 즉시, `business_auth`만 soft-delete 후 지연 hard delete) |
| FK 없는 테이블(089에서 제거) | 삭제하지 않음 — `member_id` 값만 보존, 조회 시 `MemberFallback`이 기본값 채움 |

## 1. member를 FK로 참조하는 테이블 — 탈퇴 시 hard delete

| 테이블.컬럼 | 의미 | FK 제약명 | 탈퇴 시 처리 |
|---|---|---|---|
| `genre_association.member_id` | 선호 장르 | (인라인 `REFERENCES member(id)`) | `MemberService.delete()`에서 `member.clearGenreAssociations()` → orphanRemoval hard delete |
| `favorite.member_id` | 찜한 공연 | (인라인 `REFERENCES member(id)`) | `MemberWithdrawalCleanupService.deletePersonalData()` |
| `block.member_id` | 차단한 공연 | `fk_block_member` | 〃 |
| `member_consent.member_id` | 약관 동의 이력 | `fk_member_consent_member` | 〃 |
| `performance_draft.member_id` | 작성 중인 공연 등록 폼(1:1 UNIQUE) | `fk_performance_draft_member` | 〃 |
| `inquiry.member_id` | 문의 작성자 | `fk_inquiry_member` | 〃 (본인이 쓴 문의만) |
| `report.member_id` | 신고자 | `fk_report_reporter` | 〃 (본인이 쓴 신고만) |
| `business_auth.member_id` | 계좌 인증(정산용) | `fk_business_auth_member` | 탈퇴 요청 시 `BusinessAuth::softDelete`만, 이니시스 파트너 탈퇴 표시가 계좌번호를 다시 읽어야 해서 실제 hard delete는 MQ 후처리 마지막 `purgeMember()`에서 |

## 2. member를 FK 없이 참조하는 테이블(값만 보존)

089번 changeset(`089-drop-member-fk-for-withdrawal.sql`)에서 FK를 제거. 탈퇴해도 row는 그대로 남고 `member_id`/`*_id` 값만 유지.

| 테이블.컬럼 | 의미 | 조회 시 기본값 처리 |
|---|---|---|
| `performance.member_id` | 창작자(공연 등록자) | `MemberFallback` — 닉네임 `"탈퇴한 회원"`, 연락처 null |
| `orders.member_id` | 구매자 | 〃 (`OrderAdvanceRepositoryImpl`은 회원 값 → 주문의 예매자 컬럼 → 기본값 순으로 채움) |
| `settlement.member_id` | 정산 대상(창작자) | 〃 |
| `alarm_history.member_id` | 알림 수신자 | 없음 — 조회 API가 본인 소유만 보여주므로 탈퇴 회원 알림을 노출할 일이 없음 |
| `inquiry.responder_id` | 문의 처리 관리자 | 〃 |
| `report.handled_by_id` | 신고 처리 관리자 | 〃 |
| `notice.writer_id` | 공지 작성자(관리자) | 〃 |
| `banner.writer_id` | 배너 작성자(관리자) | 〃 |

`Order.member`/`Performance.member`/`Settlement.member`의 `@JoinColumn`은 `foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)`로 선언되어 JPA 연관관계는 유지하되 DB FK는 걸지 않는다. LAZY 프록시 초기화 시 회원 row가 없으면 `EntityNotFoundException`/`ObjectNotFoundException`이 나므로 `MemberFallback.resolve()`가 이를 흡수한다. `MemberFallback.isWithdrawn()`은 row가 아예 없는 경우뿐 아니라 아직 `DELETED` 상태(MQ 후처리 진행 중)인 경우도 탈퇴로 취급한다.

## 3. member_id를 전혀 들고 있지 않는 테이블

| 테이블 | 비고 |
|---|---|
| `order_member_snapshot` | `orders.order_id`로만 연결(member FK 아님) — 주문 시점 age/gender/area/genres 스냅샷 |
| `user_log` | member FK 없이 비식별 통계 컬럼(age/gender/region 등)만 직접 저장(`UserLog`) |
| `fcm_token` | 058번 changeset에서 `member_id` 컬럼 자체를 drop — 회원 귀속은 Redis 세션 JSON에만 존재 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `member/service/MemberService.java` | `delete()` — `clearGenreAssociations()`, outbox 발행 |
| `member/service/MemberWithdrawalCleanupService.java` | `deletePersonalData()`, `purgeMember()` |
| `member/domain/MemberFallback.java` | 탈퇴 회원 참조 기본값·`isWithdrawn()` 처리 |
| `member/domain/entity/BusinessAuth.java` | `softDelete()` |
| `payment/entity/Order.java`, `performance/Performance.java`, `settlement/Settlement.java` | `member` `@JoinColumn(... NO_CONSTRAINT)` |
| `alarm/AlarmHistory.java` | `member_id` FK 없는 참조 컬럼 |
| `payment/repository/OrderAdvanceRepositoryImpl.java` | 예매자 정보 폴백 조회 |
| `userlog/UserLog.java` | member FK 없는 비식별 통계 엔티티 |
| `db/changelog/changes/001-baseline.sql` | performance/genre_association/orders 등 초기 컬럼·FK 정의 |
| `db/changelog/changes/009-add-inquiry-table.sql` | inquiry FK |
| `db/changelog/changes/015-add-business-auth-table.sql` | business_auth FK |
| `db/changelog/changes/021-add-favorite-table.sql`, `030-favorite-polymorphic-ref.sql` | favorite FK·UNIQUE 제약 변경 |
| `db/changelog/changes/031-add-settlement-table.sql` | settlement FK(이후 089에서 제거) |
| `db/changelog/changes/047-add-report-table.sql` | report FK(신고자/처리자 2개) |
| `db/changelog/changes/048-add-block-table.sql` | block FK |
| `db/changelog/changes/051-add-notice-title-writer-update-policy-target-platform.sql` | notice.writer_id FK(이후 089에서 제거) |
| `db/changelog/changes/054-add-response-fields-to-inquiry.sql` | inquiry.responder_id FK(이후 089에서 제거) |
| `db/changelog/changes/058-fcm-token-become-ledger.sql` | fcm_token.member_id 컬럼 drop |
| `db/changelog/changes/065-add-member-consent-history.sql` | member_consent FK |
| `db/changelog/changes/066-add-banner-table.sql` | banner.writer_id FK(이후 089에서 제거) |
| `db/changelog/changes/070-add-performance-draft-table.sql` | performance_draft FK |
| `db/changelog/changes/089-drop-member-fk-for-withdrawal.sql` | performance/orders/settlement/inquiry.responder_id/report.handled_by_id/notice.writer_id/banner.writer_id의 member FK 일괄 제거 |
| `db/changelog/changes/090-purge-legacy-deleted-members.sql` | 하드 삭제 전환 이전에 DELETED로 남은 회원 일괄 정리 |
| `db/changelog/changes/011-order-member-snapshot.sql` | order_member_snapshot(FK 아님, orders 참조) |
| `db/changelog/changes/117-add-alarm-history.sql` | alarm_history.member_id(FK 없음) |

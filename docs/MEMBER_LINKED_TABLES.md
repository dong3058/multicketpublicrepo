# 회원(Member) 연관 데이터 목록

회원 탈퇴 시 데이터 정리 범위. 회원 개인 데이터와 본인이 쓴 문의·신고는 행째 지우고, 공연/주문/정산과
관리자가 남긴 기록은 FK 없이 member_id 값만 남긴 채 보존한다. member row 자체도 하드 삭제한다.

## 1. member를 참조하는 테이블과 탈퇴 시 처리

| 테이블.컬럼 | 의미 | FK | 탈퇴 시 처리 |
|---|---|---|---|
| `genre_association.member_id` | 선호 장르 | 있음 | 요청 시 하드 삭제 |
| `favorite.member_id` | 찜한 공연 | `REFERENCES member(id)` | 요청 시 하드 삭제 |
| `block.member_id` | 차단한 공연 | `fk_block_member` | 요청 시 하드 삭제 |
| `member_consent.member_id` | 약관 동의 이력 | `fk_member_consent_member` | 요청 시 하드 삭제 |
| `performance_draft.member_id` | 작성 중인 공연 등록 폼(1:1 UNIQUE) | `fk_performance_draft_member` | 요청 시 하드 삭제 |
| `inquiry.member_id` | 문의 작성자 | `fk_inquiry_member` | 요청 시 하드 삭제 |
| `report.member_id` | 신고자 | `fk_report_reporter` | 요청 시 하드 삭제 |
| `business_auth.member_id` | 계좌 인증(정산용) | `fk_business_auth_member` | 요청 시 soft-delete → MQ 후처리 마지막에 하드 삭제 |
| `performance.member_id` | 창작자(공연 등록자) | 없음(089에서 제거) | 공연은 soft-delete, member_id 값 보존 |
| `orders.member_id` | 구매자 | 없음(089에서 제거) | 보존 |
| `settlement.member_id` | 정산 대상(창작자) | 없음(089에서 제거) | 보존 |
| `inquiry.responder_id` | 문의 처리 관리자 | 없음(089에서 제거) | 보존 |
| `report.handled_by_id` | 신고 처리 관리자 | 없음(089에서 제거) | 보존 |
| `notice.writer_id` | 공지 작성자(관리자) | 없음(089에서 제거) | 보존 |
| `banner.writer_id` | 배너 작성자(관리자) | 없음(089에서 제거) | 보존 |

FK가 없는 보존 행은 member row가 없어도 남고, 조회 시 `MemberFallback`이 기본값(닉네임 `"탈퇴한 회원"`,
연락처 null)을 채운다. 실행 순서는 [`ENTITY_DELETE_CASCADE.md`](ENTITY_DELETE_CASCADE.md) §1 참고.

## 2. member_id를 들고 있지 않는 테이블

| 테이블 | 비고 |
|---|---|
| `order_member_snapshot` | `orders.order_id`로만 연결(member FK 아님) — 주문 시점 age/gender/area/genres 스냅샷 |
| `user_log` | 과거엔 member FK가 있었으나 의도적으로 제거(비식별 통계 컬럼만 직접 저장) |
| `fcm_token` | 과거엔 `member_id` 컬럼이 있었으나 058번 changeset에서 컬럼 자체를 drop |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `db/changelog/changes/001-baseline.sql` | performance/orders/genre_association/favorite 등 초기 FK 정의 |
| `db/changelog/changes/009-add-inquiry-table.sql` | inquiry FK |
| `db/changelog/changes/015-add-business-auth-table.sql` | business_auth FK |
| `db/changelog/changes/021-add-favorite-table.sql` | favorite FK |
| `db/changelog/changes/031-add-settlement-table.sql` | settlement FK |
| `db/changelog/changes/047-add-report-table.sql` | report FK(신고자/처리자 2개) |
| `db/changelog/changes/048-add-block-table.sql` | block FK |
| `db/changelog/changes/051-add-notice-title-writer-update-policy-target-platform.sql` | notice.writer_id FK |
| `db/changelog/changes/058-fcm-token-become-ledger.sql` | fcm_token.member_id 컬럼 drop |
| `db/changelog/changes/065-add-member-consent-history.sql` | member_consent FK |
| `db/changelog/changes/066-add-banner-table.sql` | banner.writer_id FK |
| `db/changelog/changes/070-add-performance-draft-table.sql` | performance_draft FK |
| `db/changelog/changes/054-add-response-fields-to-inquiry.sql` | inquiry.responder_id FK |
| `db/changelog/changes/089-drop-member-fk-for-withdrawal.sql` | 보존 테이블·관리자 참조의 member FK 제거 |
| `member/service/MemberWithdrawalCleanupService.java` | 개인 데이터·member row 하드 삭제 |
| `member/domain/MemberFallback.java` | 탈퇴 회원 참조 기본값 처리 |
| `db/changelog/changes/011-order-member-snapshot.sql` | order_member_snapshot(FK 아님, orders 참조) |

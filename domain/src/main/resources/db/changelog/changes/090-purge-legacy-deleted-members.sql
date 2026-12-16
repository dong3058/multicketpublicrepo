-- liquibase formatted sql

-- changeset yeogong:090-purge-legacy-deleted-members
-- comment: 탈퇴를 하드 삭제로 바꾸기 전(soft-delete + 재로그인 복구 시절)에 DELETED로 남은 회원을 새 기준대로
--          정리한다. 공연 정리·세션 로그아웃은 당시 MQ 후처리가 이미 끝냈으므로, 여기서는
--          MemberWithdrawalCleanupService.purgeMember와 같은 범위(개인 데이터 → 계좌 인증 → member row)만 지운다.
--          이니시스 파트너 탈퇴 표시(외부 API)는 SQL로 할 수 없어 이 정리 대상에서 빠진다.
--          089에서 공연/주문/정산/관리자 참조의 member FK를 먼저 없앴으므로 그 행들은 member_id 값만 남는다.
--          087의 orders(member_id, ticket_date_id, ...) 부분 유니크 인덱스는 member id가 재사용되지 않아 영향 없다.
DELETE FROM genre_association WHERE member_id IN (SELECT id FROM member WHERE member_status = 'DELETED');
DELETE FROM favorite WHERE member_id IN (SELECT id FROM member WHERE member_status = 'DELETED');
DELETE FROM block WHERE member_id IN (SELECT id FROM member WHERE member_status = 'DELETED');
DELETE FROM member_consent WHERE member_id IN (SELECT id FROM member WHERE member_status = 'DELETED');
DELETE FROM performance_draft WHERE member_id IN (SELECT id FROM member WHERE member_status = 'DELETED');
DELETE FROM inquiry WHERE member_id IN (SELECT id FROM member WHERE member_status = 'DELETED');
DELETE FROM report WHERE member_id IN (SELECT id FROM member WHERE member_status = 'DELETED');
DELETE FROM business_auth WHERE member_id IN (SELECT id FROM member WHERE member_status = 'DELETED');
DELETE FROM member WHERE member_status = 'DELETED';

-- 삭제한 회원 데이터는 되돌릴 수 없어 롤백 구문을 두지 않는다.

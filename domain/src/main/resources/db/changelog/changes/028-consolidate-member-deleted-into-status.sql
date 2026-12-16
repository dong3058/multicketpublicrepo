-- liquibase formatted sql

-- changeset yeogong:028-consolidate-member-deleted-into-status
-- comment: member.deleted(soft-delete 플래그)를 member_status='DELETED'로 흡수한다. BANNED+deleted=true
--          같은 표현 불가능해야 할 조합이 나올 수 있던 것을 MemberStatus 단일 컬럼으로 통일하기 위함
--          (BANNED는 관리자 영구정지 결정이라 더 우선하는 상태로 보고 덮어쓰지 않는다).
UPDATE member
SET member_status = 'DELETED'
WHERE deleted = TRUE
  AND member_status <> 'BANNED';

ALTER TABLE member
    DROP COLUMN deleted;

-- rollback ALTER TABLE member ADD COLUMN deleted BOOLEAN NOT NULL DEFAULT FALSE;
-- rollback UPDATE member SET deleted = TRUE, member_status = 'COMPLETE' WHERE member_status = 'DELETED';

-- liquibase formatted sql

-- changeset yeogong:089-drop-member-fk-for-withdrawal
-- comment: 회원 탈퇴 시 member row를 하드 삭제하기 위해, 탈퇴 후에도 보존해야 하는 테이블(공연/주문/정산)과
--          관리자가 작성·처리한 기록(문의 응답자, 신고 처리자, 공지/배너 작성자)의 member FK를 제거한다.
--          member_id 값 자체는 그대로 남겨 느슨한 참조로만 유지한다. 회원 개인 데이터(찜/차단/선호 장르/
--          약관 동의/공연 등록 임시저장/계좌 인증)와 회원 본인이 쓴 문의·신고는 탈퇴 시 행째 지우므로 FK를 유지한다.
ALTER TABLE performance DROP CONSTRAINT IF EXISTS performance_member_id_fkey;
ALTER TABLE orders DROP CONSTRAINT IF EXISTS orders_member_id_fkey;
ALTER TABLE settlement DROP CONSTRAINT IF EXISTS fk_settlement_member;
ALTER TABLE inquiry DROP CONSTRAINT IF EXISTS fk_inquiry_responder;
ALTER TABLE report DROP CONSTRAINT IF EXISTS fk_report_handled_by;
ALTER TABLE notice DROP CONSTRAINT IF EXISTS fk_notice_writer;
ALTER TABLE banner DROP CONSTRAINT IF EXISTS fk_banner_writer;

-- rollback ALTER TABLE performance ADD CONSTRAINT performance_member_id_fkey FOREIGN KEY (member_id) REFERENCES member (id);
-- rollback ALTER TABLE orders ADD CONSTRAINT orders_member_id_fkey FOREIGN KEY (member_id) REFERENCES member (id);
-- rollback ALTER TABLE settlement ADD CONSTRAINT fk_settlement_member FOREIGN KEY (member_id) REFERENCES member (id);
-- rollback ALTER TABLE inquiry ADD CONSTRAINT fk_inquiry_responder FOREIGN KEY (responder_id) REFERENCES member (id);
-- rollback ALTER TABLE report ADD CONSTRAINT fk_report_handled_by FOREIGN KEY (handled_by_id) REFERENCES member (id);
-- rollback ALTER TABLE notice ADD CONSTRAINT fk_notice_writer FOREIGN KEY (writer_id) REFERENCES member (id);
-- rollback ALTER TABLE banner ADD CONSTRAINT fk_banner_writer FOREIGN KEY (writer_id) REFERENCES member (id);

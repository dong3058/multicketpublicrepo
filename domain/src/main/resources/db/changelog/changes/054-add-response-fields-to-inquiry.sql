-- liquibase formatted sql

-- changeset yeogong:054-add-response-fields-to-inquiry
-- comment: 문의(inquiry)에 응답 내용/응답자/응답일자 기록 컬럼 추가. COMPLETE/REJECT 처리 시
--          함께 저장된다(task.md 참고).
ALTER TABLE inquiry
    ADD COLUMN responder_id     BIGINT,
    ADD COLUMN response_content TEXT,
    ADD COLUMN response_date    TIMESTAMP;

ALTER TABLE inquiry
    ADD CONSTRAINT fk_inquiry_responder FOREIGN KEY (responder_id) REFERENCES member (id);

-- rollback ALTER TABLE inquiry DROP CONSTRAINT fk_inquiry_responder;
-- rollback ALTER TABLE inquiry DROP COLUMN responder_id;
-- rollback ALTER TABLE inquiry DROP COLUMN response_content;
-- rollback ALTER TABLE inquiry DROP COLUMN response_date;

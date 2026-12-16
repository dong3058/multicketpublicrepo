-- liquibase formatted sql

-- changeset yeogong:031-add-settlement-table
-- comment: 창작자 정산 요청(Settlement) 내역 테이블 추가. 창작자가 회차(ticket_date) 단위로 정산을
--          요청하면 이 테이블에 요청 금액·정산일을 기록하고, 관리자가 문의(Inquiry)를 승인하면
--          PortOne 수기 정산건(/platform/transfers/manual)을 생성한 뒤 그 결과(transfer id)를 반영한다.
CREATE TABLE settlement (
    id                    BIGSERIAL       PRIMARY KEY,
    ticket_date_id        BIGINT          NOT NULL,
    member_id             BIGINT          NOT NULL,
    requested_amount      BIGINT          NOT NULL,
    settlement_date       DATE            NOT NULL,
    settlement_status     VARCHAR(20)     NOT NULL,
    portone_transfer_id   VARCHAR(100),
    create_date           TIMESTAMP,
    update_date           TIMESTAMP,
    CONSTRAINT fk_settlement_ticket_date FOREIGN KEY (ticket_date_id) REFERENCES ticket_date (id),
    CONSTRAINT fk_settlement_member FOREIGN KEY (member_id) REFERENCES member (id)
);

CREATE INDEX idx_settlement_member_id ON settlement (member_id);

-- 같은 회차(ticket_date)에 이미 REQUESTED(처리 대기) 또는 COMPLETED(정산 완료)인 요청이 있으면
-- 새 요청을 막는다 — REJECTED(반려)는 재요청이 가능해야 하므로 부분 유니크 인덱스로 제외한다.
CREATE UNIQUE INDEX uq_settlement_ticket_date_active ON settlement (ticket_date_id)
    WHERE settlement_status <> 'REJECTED';

-- rollback DROP TABLE IF EXISTS settlement;

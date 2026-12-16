-- changeset dev:007-add-notice-table
-- comment: 관리자 공고문 테이블 추가 (취소환불규정-무료/유료, 정산방법안내)
CREATE TABLE notice (
    id          BIGSERIAL    PRIMARY KEY,
    type        VARCHAR(50)  NOT NULL,
    content     TEXT         NOT NULL,
    create_date TIMESTAMP,
    update_date TIMESTAMP
);

CREATE INDEX idx_notice_type_create
    ON notice (type, create_date DESC);

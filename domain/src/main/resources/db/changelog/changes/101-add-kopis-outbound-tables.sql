-- liquibase formatted sql

-- changeset yeogong:101-add-kopis-outbound-tables
-- comment: task.md(KOPIS 데이터 송신) — 추출(파티션 병렬)과 실제 전송(순차)을 분리하기 위한 스테이징
--          테이블 kopis_outbound_item, 그리고 청크 단위 전송 감사 로그 kopis_transmission_log를
--          추가한다. kopis_outbound_item.status(PENDING/SENT)가 재시작 시 복구 지점이다 — 추출이
--          끝난 뒤 전송 전에 배치가 죽어도 PENDING만 이어서 보내면 되고 추출을 다시 하지 않는다.
CREATE TABLE kopis_outbound_item (
    id          BIGSERIAL PRIMARY KEY,
    gubun       VARCHAR(20)  NOT NULL,
    target_date DATE         NOT NULL,
    sort_key    BIGINT       NOT NULL,
    payload     TEXT         NOT NULL,
    status      VARCHAR(10)  NOT NULL,
    create_date TIMESTAMP,
    update_date TIMESTAMP
);

CREATE INDEX idx_kopis_outbound_item_send_cursor
    ON kopis_outbound_item (gubun, target_date, status, sort_key);

CREATE TABLE kopis_transmission_log (
    id          BIGSERIAL PRIMARY KEY,
    gubun       VARCHAR(20)  NOT NULL,
    target_date DATE         NOT NULL,
    from_cnt    INTEGER      NOT NULL,
    to_cnt      INTEGER      NOT NULL,
    status      VARCHAR(10)  NOT NULL,
    status_code VARCHAR(10),
    status_msg  TEXT,
    attempt_at  TIMESTAMP    NOT NULL,
    create_date TIMESTAMP,
    update_date TIMESTAMP
);

CREATE INDEX idx_kopis_transmission_log_lookup
    ON kopis_transmission_log (gubun, target_date);

-- rollback DROP TABLE IF EXISTS kopis_transmission_log;
-- rollback DROP TABLE IF EXISTS kopis_outbound_item;

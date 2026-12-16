-- liquibase formatted sql

-- changeset yeogong:117-add-alarm-history dbms:postgresql
-- comment: 회원에게 보낸 알림 기록(alarm_history) — 제목·본문·출처(종류 + 원본 id)·읽음 여부.
--          id는 자체 채번하지 않고 알림 inbox_event.id를 그대로 쓴다(소비측이 inbox 행과 같은 문장에서 만든다).
--          source_id는 출처 종류에 따라 orders.order_id 또는 performance_notice.id를 가리켜 FK를 두지 않고,
--          member_id도 탈퇴 시 member 행이 하드 삭제되므로 FK 없이 값만 둔다.
--          (member_id, id) 인덱스로 회원별 최신순 커서 페이징을 정렬 없이 범위 스캔한다.
CREATE TABLE IF NOT EXISTS alarm_history (
    id          BIGINT       PRIMARY KEY,
    member_id   BIGINT       NOT NULL,
    subject     VARCHAR(200) NOT NULL,
    body        TEXT         NOT NULL,
    source_type VARCHAR(50)  NOT NULL,
    source_id   BIGINT       NOT NULL,
    is_read     BOOLEAN      NOT NULL DEFAULT FALSE,
    create_date TIMESTAMP,
    update_date TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_alarm_history_member_id ON alarm_history (member_id, id);

-- rollback DROP TABLE IF EXISTS alarm_history;

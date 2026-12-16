-- liquibase formatted sql

-- changeset yeogong:070-add-performance-draft-table
-- comment: task.md 6-7 — 공연 등록 폼 임시저장을 기기 로컬(SharedPreferences)에만 의존하던 것을
--          서버에도 저장할 수 있도록 한다. 창작자 1명당 진행 중인 draft는 하나로 제한한다
--          (member_id UNIQUE) — 등록 폼 자체가 "다음에 이어서 작성할 공연 하나"를 가리키는
--          용도라 여러 개를 동시에 관리할 필요가 없다고 판단했다. content는 프론트가 보내는 JSON을
--          그대로 문자열로 저장한다 — 등록 폼 필드 스펙이 계속 바뀌는 단계라 백엔드가 구조를
--          강제하면 필드 하나 추가할 때마다 스키마 마이그레이션이 필요해진다.
CREATE TABLE performance_draft (
    id           BIGSERIAL    PRIMARY KEY,
    member_id    BIGINT       NOT NULL UNIQUE,
    content      TEXT         NOT NULL,
    create_date  TIMESTAMP,
    update_date  TIMESTAMP,
    CONSTRAINT fk_performance_draft_member FOREIGN KEY (member_id) REFERENCES member (id)
);

-- rollback DROP TABLE IF EXISTS performance_draft;

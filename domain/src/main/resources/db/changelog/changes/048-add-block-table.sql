-- liquibase formatted sql

-- changeset yeogong:048-add-block-table
-- comment: 공연 차단(Block) 테이블 추가. 회원이 창작자가 직접 등록한 공연(비 KOPIS)을 신고(Report)하면
--          그 즉시 자동으로 (member_id, performance_id) 차단 레코드가 생성되어, 해당 공연이 그 회원의
--          목록/추천 조회에 더 이상 노출되지 않는다. Report가 국내 Performance만 대상으로 하므로
--          favorite처럼 폴리모픽 ref_id/performance_type을 쓰지 않고 performance_id FK를 직접 참조한다.
CREATE TABLE block (
    id             BIGSERIAL     PRIMARY KEY,
    member_id      BIGINT        NOT NULL,
    performance_id BIGINT        NOT NULL,
    deleted        BOOLEAN       NOT NULL DEFAULT FALSE,
    create_date    TIMESTAMP,
    update_date    TIMESTAMP,
    CONSTRAINT fk_block_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT fk_block_performance FOREIGN KEY (performance_id) REFERENCES performance (id),
    CONSTRAINT uq_block_member_performance UNIQUE (member_id, performance_id)
);

CREATE INDEX idx_block_member_id ON block (member_id);
CREATE INDEX idx_block_performance_id ON block (performance_id);

-- rollback DROP TABLE IF EXISTS block;

-- liquibase formatted sql

-- changeset yeogong:047-add-report-table
-- comment: 공연 신고(Report) 테이블 추가. 창작자가 직접 등록한 공연(KOPIS 연동이 아닌 공연)에 대해
--          로그인한 회원이 신고를 남기고, 관리자가 담당자/소견과 함께 COMPLETE/REJECT 처리한다.
CREATE TABLE report (
    id             BIGSERIAL     PRIMARY KEY,
    member_id      BIGINT        NOT NULL,
    performance_id BIGINT        NOT NULL,
    reason         TEXT          NOT NULL,
    status         VARCHAR(20)   NOT NULL,
    handled_by_id  BIGINT,
    opinion        TEXT,
    handled_at     TIMESTAMP,
    create_date    TIMESTAMP,
    update_date    TIMESTAMP,
    CONSTRAINT fk_report_reporter FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT fk_report_performance FOREIGN KEY (performance_id) REFERENCES performance (id),
    CONSTRAINT fk_report_handled_by FOREIGN KEY (handled_by_id) REFERENCES member (id)
);

CREATE INDEX idx_report_member_id ON report (member_id);
CREATE INDEX idx_report_performance_id ON report (performance_id);
CREATE INDEX idx_report_status ON report (status);

-- rollback DROP TABLE IF EXISTS report;

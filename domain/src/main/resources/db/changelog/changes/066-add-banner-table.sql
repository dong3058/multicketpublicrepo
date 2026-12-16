-- liquibase formatted sql

-- changeset yeogong:066-add-banner-table
-- comment: 홈 하단 배너 캐러셀용 배너 테이블 추가(task.md 7-4). 삭제는 soft delete로 처리한다
--          (task.md 추가 지시 2번 — 관리자가 즉시 내리는 행위는 deleted 플래그만 세운다). 관리자가
--          직접 지정하는 노출 순서(display_order)는 두지 않는다(task.md 추가 지시(2차) 1번) —
--          정렬 기준은 노출 종료 일시(exposure_end_date) 오름차순 하나로 고정한다.
--
--          idx_banner_exposure_period(start_date, end_date)는 공개 목록의 WHERE 조건
--          (start_date <= now <= end_date)엔 그대로 맞지만, 그 정렬 기준(ORDER BY end_date)의
--          선행 컬럼은 아니다. 다만 배너는 "홈 화면에 한 번에 노출되는 캐러셀 항목" 수준으로 행
--          자체가 항상 수십 건 이내로 작아, end_date 전용 인덱스를 추가로 만드는 이득이
--          시퀀셜 스캔+정렬 대비 실질적으로 없다고 판단해 인덱스를 새로 추가하지 않았다 — 데이터
--          규모가 실제로 커질 근거(예: 배너 등록이 배치로 대량 발생)가 생기면 그때 재검토한다.
CREATE TABLE banner (
    id                   BIGSERIAL    PRIMARY KEY,
    image_url            VARCHAR(500) NOT NULL,
    link_url             VARCHAR(500),
    exposure_start_date  TIMESTAMP    NOT NULL,
    exposure_end_date    TIMESTAMP    NOT NULL,
    deleted              BOOLEAN      NOT NULL DEFAULT FALSE,
    writer_id            BIGINT,
    create_date          TIMESTAMP,
    update_date          TIMESTAMP,
    CONSTRAINT fk_banner_writer FOREIGN KEY (writer_id) REFERENCES member (id)
);

CREATE INDEX idx_banner_exposure_period ON banner (exposure_start_date, exposure_end_date);

-- rollback DROP TABLE IF EXISTS banner;

-- liquibase formatted sql

-- changeset yeogong:059-normalize-report-reason-to-enum
-- comment: Report.reason이 자유 텍스트에서 ReportReason enum(COPYRIGHT_INFRINGEMENT/
--          FRAUD_OR_FALSE_INFORMATION/INAPPROPRIATE_CONTENT/SPAM/ETC, @Enumerated(EnumType.STRING))으로
--          바뀌면서, report 테이블에 047-add-report-table.sql 이후 이미 쌓여 있을 수 있는 자유 텍스트
--          reason 값을 그대로 두면 Hibernate가 그 문자열을 enum 상수로 매핑하지 못해 해당 신고를
--          읽는 시점(관리자 목록/상세 조회 등)에 예외가 난다. 새 enum 상수 이름과 일치하지 않는
--          기존 값을 전부 'ETC'로 백필해 배포 시점에 기존 신고 행이 깨지지 않도록 한다 — 자유
--          텍스트였던 원본 사유는 이 과정에서 보존하지 않는다(정해진 값 중 하나로만 남긴다는
--          이번 변경의 취지와도 맞다).
UPDATE report
SET reason = 'ETC'
WHERE reason NOT IN (
    'COPYRIGHT_INFRINGEMENT',
    'FRAUD_OR_FALSE_INFORMATION',
    'INAPPROPRIATE_CONTENT',
    'SPAM',
    'ETC'
);

-- rollback: 백필로 덮어쓴 원본 자유 텍스트는 복구할 수 없어 의미 있는 되돌리기가 불가능하다.

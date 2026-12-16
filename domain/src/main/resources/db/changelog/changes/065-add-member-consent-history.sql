-- liquibase formatted sql

-- changeset yeogong:065-add-member-consent-history
-- comment: 약관 동의 저장 테이블 추가(task.md 7-1). 개인정보보호법 제22조(동의 입증책임)·정보통신망법
--          제50조(광고성 정보 수신동의 보관 + 2년마다 재확인)를 근거로 한다.
--
--          task.md 추가 지시 3번/(2차) 2·1번 — "동의 본문"(consent_document)과 "회원의 동의 여부"
--          (member_consent)를 별도 테이블로 분리했다.
--          consent_document: 등록과 수정을 하나의 프로세스로 합쳤다(ConsentDocumentService.register()
--          참고) — 같은 타입에 새 문서를 등록하면 기존 현재 버전(deleted=false)은 deleted=true로
--          되돌아가고, version은 직전 버전 + 0.1(숫자, 최초 등록은 1.0)로 서버가 자동 계산한다.
--          타입별로 deleted=false인 행이 항상 정확히 하나만 "현재 버전"이다.
--          member_consent: 더 이상 append-only 이력이 아니다 — 회원·타입 하나에 대해 "현재 상태"
--          행 하나만 유지하고(member_id, type UNIQUE), 재동의/철회 시 그 행을 그대로 UPDATE한다.
--          agreed_at은 agreed=true로 실제 동의한 마지막 시각만 갱신되고, 이후 철회되거나 관리자의
--          문서 교체로 일괄 초기화(agreed=false)돼도 보존된다 — "언제 동의했었는지"의 단서
--          데이터이기 때문이다(MemberConsent.applyConsent 참고).
--
--          최초 배포 시점에는 관리자가 아직 본문을 등록하지 않았으므로, 4개 타입 모두 플레이스홀더
--          문서(version=1.0)를 시드 데이터로 함께 넣는다 — 그렇지 않으면 회원가입 자체가 막힌다
--          (필수 3종에 동의할 대상 문서 자체가 없음). 관리자가 이후 POST /admin/consent-document로
--          실제 내용으로 교체하면 된다.
CREATE TABLE consent_document (
    id          BIGSERIAL     PRIMARY KEY,
    type        VARCHAR(30)   NOT NULL,
    content     TEXT          NOT NULL,
    version     NUMERIC(6, 1) NOT NULL,
    deleted     BOOLEAN       NOT NULL DEFAULT FALSE,
    create_date TIMESTAMP,
    update_date TIMESTAMP
);

CREATE INDEX idx_consent_document_type_deleted ON consent_document (type, deleted);

INSERT INTO consent_document (type, content, version, deleted) VALUES
    ('SERVICE_TERMS', '(관리자 등록 대기 중인 플레이스홀더입니다. 실제 서비스 이용약관으로 교체해 주세요.)', 1.0, FALSE),
    ('PRIVACY_POLICY', '(관리자 등록 대기 중인 플레이스홀더입니다. 실제 개인정보처리방침으로 교체해 주세요.)', 1.0, FALSE),
    ('AGE_OVER_14', '(관리자 등록 대기 중인 플레이스홀더입니다. 실제 만 14세 이상 확인 문구로 교체해 주세요.)', 1.0, FALSE),
    ('MARKETING', '(관리자 등록 대기 중인 플레이스홀더입니다. 실제 마케팅 정보 수신동의 문구로 교체해 주세요.)', 1.0, FALSE);

CREATE TABLE member_consent (
    id          BIGSERIAL    PRIMARY KEY,
    member_id   BIGINT       NOT NULL,
    type        VARCHAR(30)  NOT NULL,
    agreed      BOOLEAN      NOT NULL,
    document_id BIGINT       NOT NULL,
    agreed_at   TIMESTAMP,
    create_date TIMESTAMP,
    update_date TIMESTAMP,
    CONSTRAINT fk_member_consent_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT fk_member_consent_document FOREIGN KEY (document_id) REFERENCES consent_document (id),
    CONSTRAINT uq_member_consent_member_type UNIQUE (member_id, type)
);

CREATE INDEX idx_member_consent_member_id ON member_consent (member_id);

-- rollback DROP TABLE IF EXISTS member_consent;
-- rollback DROP TABLE IF EXISTS consent_document;

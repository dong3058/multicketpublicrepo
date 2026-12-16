-- liquibase formatted sql

-- changeset yeogong:086-add-consent-cache-generation
-- comment: 약관 문서 교체로 무효화되는 회원 정보 Redis 캐시(member-info-key-*)를 세대별로 구분하기
--          위한 append-only 카운터 테이블(task.md 3차 지시 1·2·4번). id(BIGSERIAL)가 곧 세대
--          번호다 — ConsentDocumentService.register()가 호출될 때마다 새 행을 INSERT만 하고
--          UPDATE하는 메서드를 두지 않는다. consent_document_id는 어떤 문서 교체가 이 세대를
--          만들었는지 추적하기 위한 FK일 뿐, 실제 "현재 세대가 몇인지"는 Redis 캐시
--          (member-info-generation)가 source of truth고 이 테이블은 그 값이 언제·왜 바뀌었는지의
--          감사 로그 역할이다(RedisUserInfoService.rotateMemberInfoGeneration 참고).
CREATE TABLE consent_cache_generation (
    id                  BIGSERIAL PRIMARY KEY,
    consent_document_id BIGINT    NOT NULL,
    create_date         TIMESTAMP,
    update_date         TIMESTAMP,
    CONSTRAINT fk_consent_cache_generation_document FOREIGN KEY (consent_document_id) REFERENCES consent_document (id)
);

-- rollback DROP TABLE IF EXISTS consent_cache_generation;

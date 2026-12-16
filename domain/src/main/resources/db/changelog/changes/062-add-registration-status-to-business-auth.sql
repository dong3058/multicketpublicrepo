-- liquibase formatted sql

-- changeset yeogong:062-add-registration-status-to-business-auth
-- comment: BusinessAuthService.submit()/update()가 DB 저장(같은 트랜잭션)과 PortOne 파트너 등록
--          (외부 API 호출)을 분리하면서(외부 API 호출은 outbox/CDC 파이프라인으로 이동) 그 진행
--          상태를 추적할 컬럼이 필요해졌다 — PENDING(등록 진행 중)/SUCCESS(등록 완료)/FAIL(등록
--          실패, 재시도 대상). 기존 코드는 BusinessAuth 저장과 PortOne 호출이 한 트랜잭션이라
--          PortOne이 실패하면 저장 자체가 롤백됐으므로, 지금 DB에 남아있는 모든 row는 PortOne
--          등록이 이미 성공한 상태였다는 뜻이라 기본값 SUCCESS로 백필한다.
ALTER TABLE business_auth ADD COLUMN IF NOT EXISTS registration_status VARCHAR(20) NOT NULL DEFAULT 'SUCCESS';

-- rollback ALTER TABLE business_auth DROP COLUMN IF EXISTS registration_status;

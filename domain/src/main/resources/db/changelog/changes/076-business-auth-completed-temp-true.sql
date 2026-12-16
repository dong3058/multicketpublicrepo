-- liquibase formatted sql

-- changeset dong3058:076-business-auth-completed-temp-true
-- comment: (임시 조치, task.md "KG이니시스 API 임시 비활성화" 항목) KG이니시스 계좌 인증 프로세스
--          (BusinessAuthController)를 컨트롤러 단에서 막아두는 동안, 이미 가입한 creator가
--          business_auth_completed=false로 남아 @RequireBusinessAuth 게이트(공연 등록 등)에
--          막히지 않도록 기존 creator 전원을 true로 일괄 채운다(Member.businessAuthCompleted
--          javadoc/resetBusinessAuthCompleted() 참고 — 신규 회원 기본값도 애플리케이션 레벨에서
--          true로 바꿨다). 컬럼 DEFAULT도 함께 true로 바꿔 이 기간 동안 생성되는 행이 DB 레벨에서도
--          일관되게 true로 시작하게 한다. KG이니시스 API가 다시 열리면 DEFAULT를 FALSE로 되돌리는
--          후속 changeset이 필요하다(기존 creator 값을 다시 false로 되돌릴지는 그때 별도 판단 필요 —
--          이 changeset은 되돌리지 않는다).

UPDATE member
SET business_auth_completed = TRUE
WHERE member_type = 'CREATOR'
  AND business_auth_completed = FALSE;

ALTER TABLE member
    ALTER COLUMN business_auth_completed SET DEFAULT TRUE;

-- rollback UPDATE member SET business_auth_completed = FALSE WHERE member_type = 'CREATOR';
-- rollback ALTER TABLE member ALTER COLUMN business_auth_completed SET DEFAULT FALSE;

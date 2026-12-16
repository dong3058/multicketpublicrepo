-- liquibase formatted sql

-- changeset dong3058:080-business-auth-completed-creator-only-default
-- comment: (버그 수정, task.md 1번) 076에서 KG이니시스 임시 비활성화 조치로 business_auth_completed
--          컬럼 DEFAULT를 TRUE로 바꿨는데, 애플리케이션 레벨(Member 엔티티 필드 기본값)도 함께
--          memberType과 무관하게 신규 회원 전체에 true가 적용되고 있었다 — 정작 이 플래그는 creator
--          계좌/파트너 인증 완료 여부만 나타내는 값이라 AUDIENCE/MASTER 회원에게는 의미가 없고,
--          인증한 적 없는 회원이 MemberResponse.businessAuthCompleted로 "인증완료"처럼 보이는
--          문제였다. Member 생성자를 memberType==CREATOR일 때만 true로 세팅하도록 고치면서, 컬럼
--          DEFAULT도 "creator가 아닌 회원이 더 흔하다"는 전제로 FALSE로 되돌린다(creator 신규
--          가입 시의 true는 JPA가 매 insert마다 값을 명시적으로 보내므로 이 DEFAULT와 무관하게
--          계속 true로 채워진다 — 이 DEFAULT는 raw SQL 등 JPA를 거치지 않는 경로에만 영향).
--          이 브랜치(fix/api)는 아직 master에 병합·배포된 적이 없어(CLAUDE.md 참고) 076 이후 실제
--          운영 DB에 audience/master 회원이 잘못된 값으로 쌓인 적이 없다고 보고, 기존 행에 대한
--          별도 백필은 생략한다.

ALTER TABLE member
    ALTER COLUMN business_auth_completed SET DEFAULT FALSE;

-- rollback ALTER TABLE member ALTER COLUMN business_auth_completed SET DEFAULT TRUE;

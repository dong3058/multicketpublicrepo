-- liquibase formatted sql

-- changeset dev:032-rename-business-auth-b-no-to-business-no
-- comment: business_auth.b_no 컬럼명을 business_no로 변경 (엔티티 필드명 bNo -> businessNo 리네이밍에 맞춤)
ALTER TABLE business_auth RENAME COLUMN b_no TO business_no;
ALTER TABLE business_auth RENAME CONSTRAINT uq_business_auth_b_no TO uq_business_auth_business_no;

-- rollback ALTER TABLE business_auth RENAME CONSTRAINT uq_business_auth_business_no TO uq_business_auth_b_no;
-- rollback ALTER TABLE business_auth RENAME COLUMN business_no TO b_no;

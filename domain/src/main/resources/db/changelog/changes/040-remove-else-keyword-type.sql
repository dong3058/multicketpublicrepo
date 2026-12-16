-- liquibase formatted sql

-- changeset dev:040-remove-else-keyword-type
-- comment: KeywordType.ELSE를 enum에서 제거하면서, search_keyword에 남아있는 ELSE 행을 먼저 지운다.
--          @Enumerated(EnumType.STRING)로 매핑되므로, 이 삭제 없이 ELSE 행이 남아있으면
--          findAllByDeletedFalse() 등 전체 조회 시 Hibernate가 "ELSE" 문자열을 KeywordType으로
--          역직렬화하지 못해 예외가 발생한다(방어 로직).
DELETE FROM search_keyword WHERE keyword_type = 'ELSE';

-- rollback: 데이터 삭제 rollback 불가 (ELSE는 enum에서도 제거되어 되살릴 대상이 없음)

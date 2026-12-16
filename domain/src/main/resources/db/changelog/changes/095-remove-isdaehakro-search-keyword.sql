-- liquibase formatted sql

-- changeset yeogong:095-remove-isdaehakro-search-keyword dbms:postgresql
-- comment: 대학로 전용 검색 키워드 타입(ISDAEHAKRO)을 없애고 GENRE 키워드의 DAEHAKRO 하나로 대체한다.
--          KeywordType enum에서 ISDAEHAKRO가 빠지므로 남은 행은 엔티티 조회 시 enum 변환에 실패한다.
--          GENRE/DAEHAKRO 행이 없으면 활성 상태로 만들고(이미 있으면 그 활성/비활성 상태를 그대로 둔다),
--          ISDAEHAKRO 행은 지운다.
INSERT INTO search_keyword (keyword_type, keyword, deleted)
SELECT 'GENRE', 'DAEHAKRO', FALSE
WHERE NOT EXISTS (SELECT 1 FROM search_keyword WHERE keyword_type = 'GENRE' AND keyword = 'DAEHAKRO');

DELETE FROM search_keyword WHERE keyword_type = 'ISDAEHAKRO';

-- rollback INSERT INTO search_keyword (keyword_type, keyword, deleted) SELECT 'ISDAEHAKRO', 'DAEHAKRO', FALSE WHERE NOT EXISTS (SELECT 1 FROM search_keyword WHERE keyword_type = 'ISDAEHAKRO');

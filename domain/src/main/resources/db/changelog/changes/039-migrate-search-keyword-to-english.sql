-- liquibase formatted sql

-- changeset dev:039-migrate-search-keyword-to-english
-- comment: SearchKeywordInitializer가 GENRE/ISDAEHAKRO/OVERSEA 키워드를 한글 대신 영문 enum
--          상수명으로 저장하도록 바뀌면서, 기존에 한글로 저장돼 있던 행들을 영문으로 맞춘다.
--          영문 값이 이미 별도 행으로 존재하면(앱이 이미 재기동되어 초기화가 새 영문 행을 추가한
--          경우) 한글 행은 삭제하고, 없으면 한글 행 자체를 영문으로 rename한다 — 중복 행 방지.
--          ELSE·FREE는 대응 enum이 없는 자유 텍스트라 이 마이그레이션 대상이 아니다.

CREATE TEMP TABLE search_keyword_ko_to_en (
    keyword_type VARCHAR(30),
    ko           VARCHAR(255),
    en           VARCHAR(255)
);

INSERT INTO search_keyword_ko_to_en (keyword_type, ko, en) VALUES
    ('GENRE', '연극', 'PLAY'),
    ('GENRE', '뮤지컬', 'MUSICAL'),
    ('GENRE', '아동가족극', 'CHILDREN_FAMILY'),
    ('GENRE', '실험창작극', 'EXPERIMENTAL'),
    ('GENRE', '학교공연', 'SCHOOL'),
    ('GENRE', '페스티벌', 'FESTIVAL'),
    ('ISDAEHAKRO', '대학로', 'DAEHAKRO'),
    ('OVERSEA', 'United States Of America', 'US'),
    ('OVERSEA', 'Great Britain', 'GB'),
    ('OVERSEA', 'Europe', 'EU'),
    ('OVERSEA', 'etc', 'ETC');

-- 영문 값이 이미 별도 행으로 존재하는 한글 행은 삭제 (중복 방지)
DELETE FROM search_keyword sk
USING search_keyword_ko_to_en map
WHERE sk.keyword_type = map.keyword_type
  AND sk.keyword = map.ko
  AND EXISTS (
      SELECT 1 FROM search_keyword sk2
      WHERE sk2.keyword_type = map.keyword_type
        AND sk2.keyword = map.en
        AND sk2.id <> sk.id
  );

-- 나머지 한글 행은 영문으로 rename (deleted 여부·id는 그대로 유지)
UPDATE search_keyword sk
SET keyword = map.en
FROM search_keyword_ko_to_en map
WHERE sk.keyword_type = map.keyword_type
  AND sk.keyword = map.ko;

DROP TABLE search_keyword_ko_to_en;

-- rollback: 데이터 언어 변환 rollback 불가 (한글 원본 복원 대상 없음)

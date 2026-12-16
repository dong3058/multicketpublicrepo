-- liquibase formatted sql

-- changeset yeogong:114-activate-festival-genre-keyword dbms:postgresql
-- comment: 실험창작극 탭을 연극제·축제 탭으로 바꾸면서 공연 카테고리(GENRE 검색어)에 FESTIVAL이 반드시 보이게 한다.
--          SearchKeywordInitializer는 행이 없을 때만 넣고 관리자가 지운(deleted = true) 행은 되살리지 않으므로,
--          없으면 넣고 지워져 있으면 되살린다. 실험창작극은 CollectedGenrePolicy가 응답에서 가리므로 여기서 지우지 않는다.
INSERT INTO search_keyword (keyword_type, keyword, deleted)
SELECT 'GENRE', 'FESTIVAL', FALSE
WHERE NOT EXISTS (SELECT 1 FROM search_keyword WHERE keyword_type = 'GENRE' AND keyword = 'FESTIVAL');

UPDATE search_keyword SET deleted = FALSE WHERE keyword_type = 'GENRE' AND keyword = 'FESTIVAL';

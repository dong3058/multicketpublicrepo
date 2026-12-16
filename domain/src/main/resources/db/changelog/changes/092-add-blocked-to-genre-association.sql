-- liquibase formatted sql

-- changeset yeogong:092-add-blocked-to-genre-association dbms:postgresql
-- comment: genre_association에 blocked 플래그를 추가한다. KOPIS 수집을 중단한 장르(클래식/국악/대중음악/무용/서커스·마술/복합)의
--          연결은 blocked = TRUE로 두고, 조회는 blocked = FALSE인 연결만 본다(장르 표시, 장르 필터, KOPIS 공연 노출 여부).
--          공연/연결 데이터는 지우지 않으므로 플래그만 되돌리면 다시 보인다.
--
--          1) 비수집 장르 연결(공연에 붙은 것)을 blocked = TRUE로 채운다. 회원 선호 장르 연결(member_id)은 건드리지 않는다.
--             그 외 모든 장르(FREE/DAEHAKRO 포함)는 구분 없이 blocked = FALSE로 둔다. 이후 저장 경로는
--             GenreAssociation.forPerformance가 같은 규칙으로 값을 채운다.
--          blocked 전용 인덱스는 두지 않는다: 값이 대부분 FALSE라 선택도가 낮고, 조회는 performance_id 기준
--          기존 인덱스(idx_ga_performance)로 연결 몇 건을 찾은 뒤 blocked를 확인하면 충분하다.
ALTER TABLE genre_association
    ADD COLUMN IF NOT EXISTS blocked BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE genre_association ga
SET blocked = TRUE
FROM genre g
WHERE g.id = ga.genre_id
  AND ga.performance_id IS NOT NULL
  AND g.genre_type IN ('CLASSICAL', 'KOREAN_TRADITIONAL', 'POPULAR_MUSIC', 'DANCE', 'CIRCUS_MAGIC', 'COMPLEX');

-- rollback ALTER TABLE genre_association DROP COLUMN IF EXISTS blocked;

-- liquibase formatted sql

-- changeset dev:013-cleanup-invalid-genres
-- comment: 유효하지 않은 genre(PLAY·MUSICAL·CHILDREN_FAMILY·EXPERIMENTAL·SCHOOL 외) 및 연관 genre_association·performance 정리

-- ── 1. genre_association 삭제 (무효 genre에 연결된 모든 association) ────────────
DELETE FROM genre_association
WHERE genre_id IN (
    SELECT id FROM genre
    WHERE  genre_type NOT IN ('PLAY','MUSICAL','CHILDREN_FAMILY','EXPERIMENTAL','SCHOOL')
);

-- ── 2. performance 삭제 (유효 genre_association이 하나도 남지 않은 공연) ──────────
DELETE FROM performance
WHERE id NOT IN (
    SELECT DISTINCT performance_id
    FROM   genre_association
    WHERE  performance_id IS NOT NULL
);

-- ── 3. 무효 genre 삭제 ───────────────────────────────────────────────────────
DELETE FROM genre
WHERE genre_type NOT IN ('PLAY','MUSICAL','CHILDREN_FAMILY','EXPERIMENTAL','SCHOOL');

-- rollback: 데이터 삭제 rollback 불가 (테스트 서버 데이터 정리 목적)

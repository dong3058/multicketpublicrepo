-- liquibase formatted sql

-- changeset yeogong:030-favorite-polymorphic-ref
-- comment: favorite가 국내 공연(Performance)뿐 아니라 해외 공연(OverseaPerformance)도 가리킬 수 있도록
--          performance_id FK를 ref_id + performance_type(PERFORMANCE/OVERSEA) 폴리모픽 참조로 전환한다.
--          기존 행은 전부 국내 공연 즐겨찾기였으므로 ref_id=performance_id, performance_type='PERFORMANCE'로 백필한다.
ALTER TABLE favorite
    ADD COLUMN ref_id           BIGINT,
    ADD COLUMN performance_type VARCHAR(20);

UPDATE favorite SET ref_id = performance_id, performance_type = 'PERFORMANCE';

ALTER TABLE favorite
    ALTER COLUMN ref_id SET NOT NULL,
    ALTER COLUMN performance_type SET NOT NULL;

ALTER TABLE favorite
    DROP CONSTRAINT IF EXISTS uq_favorite_member_performance,
    DROP CONSTRAINT IF EXISTS favorite_performance_id_fkey,
    DROP COLUMN performance_id;

ALTER TABLE favorite
    ADD CONSTRAINT uq_favorite_member_ref UNIQUE (member_id, ref_id, performance_type);

DROP INDEX IF EXISTS idx_favorite_performance_id;
CREATE INDEX IF NOT EXISTS idx_favorite_ref ON favorite (ref_id, performance_type);

-- rollback ALTER TABLE favorite ADD COLUMN performance_id BIGINT;
-- rollback UPDATE favorite SET performance_id = ref_id WHERE performance_type = 'PERFORMANCE';
-- rollback DELETE FROM favorite WHERE performance_type <> 'PERFORMANCE';
-- rollback ALTER TABLE favorite ALTER COLUMN performance_id SET NOT NULL;
-- rollback ALTER TABLE favorite ADD CONSTRAINT favorite_performance_id_fkey FOREIGN KEY (performance_id) REFERENCES performance(id);
-- rollback ALTER TABLE favorite DROP CONSTRAINT IF EXISTS uq_favorite_member_ref;
-- rollback ALTER TABLE favorite DROP COLUMN ref_id;
-- rollback ALTER TABLE favorite DROP COLUMN performance_type;
-- rollback ALTER TABLE favorite ADD CONSTRAINT uq_favorite_member_performance UNIQUE (member_id, performance_id);
-- rollback DROP INDEX IF EXISTS idx_favorite_ref;
-- rollback CREATE INDEX IF NOT EXISTS idx_favorite_performance_id ON favorite (performance_id);

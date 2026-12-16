-- liquibase formatted sql

-- changeset yeogong:094-move-daehakro-from-region-to-genre dbms:postgresql
-- comment: 대학로를 지역(Area/Region)에서 빼고 장르(GenreType.DAEHAKRO) 하나로 합친다. 두 enum에서
--          DAEHAKRO 상수가 사라지므로, 남아 있는 값을 그대로 두면 엔티티 조회 시 enum 변환에 실패한다.
--          1) 지역이 대학로인 공연: 대학로 장르 연결만 붙인다(이미 있으면 건너뜀). 공연의 지역(area/region)은
--             여기서 바꾸지 않는다 — 앱 기동 시 DaehakroAreaBackfillRunner가 KOPIS 상세 조회로 실제 시/도를
--             받아 다시 채운다(원본이 없는 창작자 공연만 서울).
--          2) 회원 선호 지역 / 주문 회원 스냅샷 / 행동 로그의 region이 대학로면 서울로 바꾼다.
--          3) 행동 로그 meta_data JSON의 filterRegion/performanceRegion 값도 서울로 바꾼다
--             (MetaDataConverter가 기본 ObjectMapper라 모르는 enum 값이면 역직렬화에 실패한다).
INSERT INTO genre (genre_type)
SELECT 'DAEHAKRO'
WHERE NOT EXISTS (SELECT 1 FROM genre WHERE genre_type = 'DAEHAKRO');

INSERT INTO genre_association (genre_id, performance_id, blocked)
SELECT g.id, p.id, FALSE
FROM performance p
JOIN genre g ON g.genre_type = 'DAEHAKRO'
WHERE p.area = 'DAEHAKRO'
  AND NOT EXISTS (SELECT 1 FROM genre_association ga
                  WHERE ga.performance_id = p.id AND ga.genre_id = g.id);

UPDATE member SET region = 'SEOUL' WHERE region = 'DAEHAKRO';
UPDATE order_member_snapshot SET region = 'SEOUL' WHERE region = 'DAEHAKRO';
UPDATE user_log SET region = 'SEOUL' WHERE region = 'DAEHAKRO';

UPDATE user_log
SET meta_data = regexp_replace(meta_data::text,
        '"(filterRegion|performanceRegion)"\s*:\s*"DAEHAKRO"', '"\1":"SEOUL"', 'g')::json
WHERE meta_data::text ~ '"(filterRegion|performanceRegion)"\s*:\s*"DAEHAKRO"';

-- 대학로였던 행을 서울과 구분할 수 없어 되돌리지 않는다.
-- rollback empty

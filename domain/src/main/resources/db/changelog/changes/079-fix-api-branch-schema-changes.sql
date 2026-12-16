-- liquibase formatted sql

-- changeset dev:079-fix-api-branch-schema-changes
-- comment: fix/api 브랜치에서 추가된 스키마 변경을 파일 1개로 합쳤다(사용자 요청) — 원래
--          079-remap-region-to-province-level.sql/080-order-payment-method.sql 두 changeset으로
--          나뉘어 있었는데, 이 브랜치가 아직 master에 병합·배포되지 않아 어떤 환경에도 적용된 적이
--          없어 changeset id를 바꿔도 안전하다(이미 적용된 changeset의 id를 바꾸면 Liquibase가
--          다시 실행하려 들지만, 여기 해당 사항 없음). 세 가지를 한 번에 처리한다:
--          1) Region enum 재구성(8개 광역권 → 시/도 단위)에 따른 performance.region 백필
--          2) orders.payment_method 컬럼 추가
--          3) area는 KOPIS 원본 데이터 보존용(Performance 전용)으로만 쓰고, 그 외(회원 선호 지역,
--             주문/로그 스냅샷)는 Region을 쓰기로 한 정리 — member/order_member_snapshot/user_log의
--             area 컬럼을 region으로 이름 바꾸고 값도 같은 규칙(GWANGJU/JEONNAM → GWANGJU_JEONNAM,
--             나머지는 이름 그대로)으로 다시 채운다.

-- ── 1) Region 재구성에 따른 performance.region 백필 ──────────────────────────
-- 옛 region 값이 아니라 같은 행의 area 값을 기준으로 Region.from(Area)와 동일한 규칙으로 다시
-- 계산한다(region은 항상 area로부터 파생되는 값이라 area만 있으면 정확히 복원 가능 — 041번
-- changelog가 area/region 값 자체를 한글→영문으로 바꿀 때 썼던 것과 같은 방식).
UPDATE performance
SET region = CASE area
    WHEN 'SEOUL' THEN 'SEOUL'
    WHEN 'INCHEON' THEN 'INCHEON'
    WHEN 'GYEONGGI' THEN 'GYEONGGI'
    WHEN 'DAEJEON' THEN 'DAEJEON'
    WHEN 'SEJONG' THEN 'SEJONG'
    WHEN 'CHUNGBUK' THEN 'CHUNGBUK'
    WHEN 'CHUNGNAM' THEN 'CHUNGNAM'
    WHEN 'DAEGU' THEN 'DAEGU'
    WHEN 'BUSAN' THEN 'BUSAN'
    WHEN 'ULSAN' THEN 'ULSAN'
    WHEN 'GYEONGBUK' THEN 'GYEONGBUK'
    WHEN 'GYEONGNAM' THEN 'GYEONGNAM'
    WHEN 'GWANGJU' THEN 'GWANGJU_JEONNAM'
    WHEN 'JEONNAM' THEN 'GWANGJU_JEONNAM'
    WHEN 'JEONBUK' THEN 'JEONBUK'
    WHEN 'GANGWON' THEN 'GANGWON'
    WHEN 'JEJU' THEN 'JEJU'
    WHEN 'DAEHAKRO' THEN 'DAEHAKRO'
    WHEN 'ETC' THEN 'ETC'
    ELSE 'ETC'
END;

-- ── 2) 결제 확정 시점에 저장할 결제수단 컬럼 ──────────────────────────────────
-- 기존 주문은 결제 확정 시점에 이 컬럼 자체가 없어 값을 채울 수 없으므로 NULL로 남는다(관리자
-- 화면은 이 컬럼이 비어있으면 여전히 PortOne 실시간 조회로 보여준다).
ALTER TABLE orders ADD COLUMN payment_method VARCHAR(50);

-- ── 3) area(Performance 전용) / region(그 외 전부) 정리 ──────────────────────
-- member/order_member_snapshot/user_log 세 테이블 모두 컬럼명을 area → region으로 바꾸고,
-- 광주/전남만 GWANGJU_JEONNAM으로 합치고 나머지는 이름 그대로 유지한다(Region이 대부분의 값에서
-- Area와 1:1이라 이 세 값 외에는 변환이 필요 없다). Performance.area는 그대로 둔다 — KOPIS
-- 원본 지역명을 보존하는 유일한 필드로 계속 남는다.
ALTER TABLE member RENAME COLUMN area TO region;
UPDATE member
SET region = CASE region
    WHEN 'GWANGJU' THEN 'GWANGJU_JEONNAM'
    WHEN 'JEONNAM' THEN 'GWANGJU_JEONNAM'
    ELSE region
END;

ALTER TABLE order_member_snapshot RENAME COLUMN area TO region;
UPDATE order_member_snapshot
SET region = CASE region
    WHEN 'GWANGJU' THEN 'GWANGJU_JEONNAM'
    WHEN 'JEONNAM' THEN 'GWANGJU_JEONNAM'
    ELSE region
END;

ALTER TABLE user_log RENAME COLUMN area TO region;
UPDATE user_log
SET region = CASE region
    WHEN 'GWANGJU' THEN 'GWANGJU_JEONNAM'
    WHEN 'JEONNAM' THEN 'GWANGJU_JEONNAM'
    ELSE region
END;

-- rollback: UPDATE performance SET region = CASE area WHEN 'SEOUL' THEN 'CAPITAL' WHEN 'INCHEON' THEN 'CAPITAL' WHEN 'GYEONGGI' THEN 'CAPITAL' WHEN 'DAEJEON' THEN 'CHUNGCHEONG' WHEN 'SEJONG' THEN 'CHUNGCHEONG' WHEN 'CHUNGBUK' THEN 'CHUNGCHEONG' WHEN 'CHUNGNAM' THEN 'CHUNGCHEONG' WHEN 'DAEGU' THEN 'YEONGNAM' WHEN 'BUSAN' THEN 'YEONGNAM' WHEN 'ULSAN' THEN 'YEONGNAM' WHEN 'GYEONGBUK' THEN 'YEONGNAM' WHEN 'GYEONGNAM' THEN 'YEONGNAM' WHEN 'GWANGJU' THEN 'HONAM' WHEN 'JEONBUK' THEN 'HONAM' WHEN 'JEONNAM' THEN 'HONAM' WHEN 'GANGWON' THEN 'GANGWON' WHEN 'JEJU' THEN 'JEJU' WHEN 'DAEHAKRO' THEN 'DAEHAKRO' WHEN 'ETC' THEN 'ETC' ELSE 'ETC' END; ALTER TABLE orders DROP COLUMN payment_method; ALTER TABLE member RENAME COLUMN region TO area; ALTER TABLE order_member_snapshot RENAME COLUMN region TO area; ALTER TABLE user_log RENAME COLUMN region TO area;

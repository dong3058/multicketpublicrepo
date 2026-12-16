-- liquibase formatted sql

-- changeset dev:041-migrate-area-region-values-to-english
-- comment: Area/Region enum 상수명이 한글(서울특별시 등)에서 영문(SEOUL 등)으로 바뀌면서
--          (d3be42b, Unify Area/Region/Genre enums to English), @Enumerated(EnumType.STRING)로
--          매핑된 performance.area/region, member.area, user_log.area 컬럼에 남아있던 기존
--          한글 값을 Hibernate가 더 이상 enum으로 역직렬화하지 못해 조회 시 예외가 발생한다.
--          이 컬럼들에 남아있는 한글 값을 새 영문 enum 상수명으로 백필한다.

UPDATE performance
SET area = CASE area
    WHEN '서울특별시' THEN 'SEOUL'
    WHEN '인천광역시' THEN 'INCHEON'
    WHEN '대전광역시' THEN 'DAEJEON'
    WHEN '대구광역시' THEN 'DAEGU'
    WHEN '광주광역시' THEN 'GWANGJU'
    WHEN '부산광역시' THEN 'BUSAN'
    WHEN '울산광역시' THEN 'ULSAN'
    WHEN '세종특별자치시' THEN 'SEJONG'
    WHEN '경기도' THEN 'GYEONGGI'
    WHEN '충청북도' THEN 'CHUNGBUK'
    WHEN '충청남도' THEN 'CHUNGNAM'
    WHEN '경상북도' THEN 'GYEONGBUK'
    WHEN '경상남도' THEN 'GYEONGNAM'
    WHEN '전북특별자치도' THEN 'JEONBUK'
    WHEN '전라남도' THEN 'JEONNAM'
    WHEN '강원특별자치도' THEN 'GANGWON'
    WHEN '제주특별자치도' THEN 'JEJU'
    WHEN '대학로' THEN 'DAEHAKRO'
    WHEN '기타' THEN 'ETC'
    ELSE area
END
WHERE area IN ('서울특별시', '인천광역시', '대전광역시', '대구광역시', '광주광역시', '부산광역시',
                '울산광역시', '세종특별자치시', '경기도', '충청북도', '충청남도', '경상북도',
                '경상남도', '전북특별자치도', '전라남도', '강원특별자치도', '제주특별자치도',
                '대학로', '기타');

UPDATE performance
SET region = CASE region
    WHEN '수도권' THEN 'CAPITAL'
    WHEN '충청권' THEN 'CHUNGCHEONG'
    WHEN '영남권' THEN 'YEONGNAM'
    WHEN '호남권' THEN 'HONAM'
    WHEN '강원' THEN 'GANGWON'
    WHEN '제주' THEN 'JEJU'
    WHEN '대학로' THEN 'DAEHAKRO'
    WHEN '기타' THEN 'ETC'
    ELSE region
END
WHERE region IN ('수도권', '충청권', '영남권', '호남권', '강원', '제주', '대학로', '기타');

UPDATE member
SET area = CASE area
    WHEN '서울특별시' THEN 'SEOUL'
    WHEN '인천광역시' THEN 'INCHEON'
    WHEN '대전광역시' THEN 'DAEJEON'
    WHEN '대구광역시' THEN 'DAEGU'
    WHEN '광주광역시' THEN 'GWANGJU'
    WHEN '부산광역시' THEN 'BUSAN'
    WHEN '울산광역시' THEN 'ULSAN'
    WHEN '세종특별자치시' THEN 'SEJONG'
    WHEN '경기도' THEN 'GYEONGGI'
    WHEN '충청북도' THEN 'CHUNGBUK'
    WHEN '충청남도' THEN 'CHUNGNAM'
    WHEN '경상북도' THEN 'GYEONGBUK'
    WHEN '경상남도' THEN 'GYEONGNAM'
    WHEN '전북특별자치도' THEN 'JEONBUK'
    WHEN '전라남도' THEN 'JEONNAM'
    WHEN '강원특별자치도' THEN 'GANGWON'
    WHEN '제주특별자치도' THEN 'JEJU'
    WHEN '대학로' THEN 'DAEHAKRO'
    WHEN '기타' THEN 'ETC'
    ELSE area
END
WHERE area IN ('서울특별시', '인천광역시', '대전광역시', '대구광역시', '광주광역시', '부산광역시',
                '울산광역시', '세종특별자치시', '경기도', '충청북도', '충청남도', '경상북도',
                '경상남도', '전북특별자치도', '전라남도', '강원특별자치도', '제주특별자치도',
                '대학로', '기타');

UPDATE user_log
SET area = CASE area
    WHEN '서울특별시' THEN 'SEOUL'
    WHEN '인천광역시' THEN 'INCHEON'
    WHEN '대전광역시' THEN 'DAEJEON'
    WHEN '대구광역시' THEN 'DAEGU'
    WHEN '광주광역시' THEN 'GWANGJU'
    WHEN '부산광역시' THEN 'BUSAN'
    WHEN '울산광역시' THEN 'ULSAN'
    WHEN '세종특별자치시' THEN 'SEJONG'
    WHEN '경기도' THEN 'GYEONGGI'
    WHEN '충청북도' THEN 'CHUNGBUK'
    WHEN '충청남도' THEN 'CHUNGNAM'
    WHEN '경상북도' THEN 'GYEONGBUK'
    WHEN '경상남도' THEN 'GYEONGNAM'
    WHEN '전북특별자치도' THEN 'JEONBUK'
    WHEN '전라남도' THEN 'JEONNAM'
    WHEN '강원특별자치도' THEN 'GANGWON'
    WHEN '제주특별자치도' THEN 'JEJU'
    WHEN '대학로' THEN 'DAEHAKRO'
    WHEN '기타' THEN 'ETC'
    ELSE area
END
WHERE area IN ('서울특별시', '인천광역시', '대전광역시', '대구광역시', '광주광역시', '부산광역시',
                '울산광역시', '세종특별자치시', '경기도', '충청북도', '충청남도', '경상북도',
                '경상남도', '전북특별자치도', '전라남도', '강원특별자치도', '제주특별자치도',
                '대학로', '기타');

-- rollback: 데이터 언어 변환 rollback 불가 (한글 원본 복원 대상 없음)

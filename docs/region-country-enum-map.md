# 지역/국가 관련 Enum 관계도

국내 공연(KOPIS)과 해외 공연(Ticketmaster)은 "지역/국가"를 나타내는 enum을 각각 독립적으로 갖고
있는데, 둘 다 **원본 세분 값 → 그룹핑용 필터 값**이라는 동일한 2단 구조를 따른다. 이 문서는 그
두 체계와, 서로 대응되는 지점·대응되지 않는 지점(비일관성)을 정리한다.

관련 클래스는 전부 4개뿐이다 — `performance.dto.Area`/`Region`(국내),
`performance.overseas.domain.CountryCode`/`CountryTag`(해외). `favorite.PerformanceType`
(PERFORMANCE/OVERSEA)이 두 체계 중 어느 쪽을 볼지 결정하는 공통 판별자 역할을 한다.

## 한눈에 비교

| | 국내 (KOPIS) | 해외 (Ticketmaster) |
|---|---|---|
| 원본 세분 값 | `Area` — KOPIS 행정구역 17개 + `ETC` = 18개 (대학로는 지역이 아니라 장르 `GenreType.DAEHAKRO`) | `CountryCode` — ISO 국가 약 80개 + `EU`(가상 그룹 코드) + `ETC` = 82개 |
| 필터 값 | `Region` — 시/도 단위 16개(광주·전남만 `GWANGJU_JEONNAM` 하나로 통합) + `ETC` = 17개. Area와 거의 1:1(task.md 추가 지시 1번으로 8개 광역권 묶음에서 이 구조로 재구성됨 — 아래 "변경 이력" 참고) | `CountryTag` — `US`/`GB`/`EU`/`ETC` (4개, 여전히 굵은 4구간 그룹핑) |
| 세분 → 그룹 변환 | `Region.from(Area area)` (static) | `CountryTag.from(CountryCode code)` (static) |
| 외부 원시값 → 세분 값 매핑 | `Area.fromKoreanName(String)`(모르면 예외) / `Area.resolveFromKoreanName(String)`(모르면 `ETC` 폴백 + 경고 로그) | `CountryCode.fromCode(String)`(모르면 `null`, 예외 없음) |
| 엔티티에 저장되는 컬럼 | `Performance.area` + `Performance.region` (둘 다 컬럼, region은 area로부터 파생돼 함께 저장) | `OverseaPerformance.country` + `OverseaPerformance.countryTag` (동일 패턴) |
| 목록 조회 필터 파라미터 | `PerformancePageRequest.region: Region` | `OverseaPageRequest.countryTag: CountryTag` |
| 검색 키워드 시스템(`KeywordType`) | 대학로 전용 타입 없음 — `GENRE` 키워드의 `DAEHAKRO`(조회는 `genre=DAEHAKRO`) | `OVERSEA` — `CountryTag.values()` 4개 전부 저장 |
| 자동완성(Redis, `AutoCompleteData`) | 필드 없음 — 국내 문서는 지역 값을 안 실음 | `countryTag: CountryTag` 필드로 실림 |
| 관리자 조회용 목록 API | 없음 (Area/Region enum 값 자체를 그대로 노출하는 별도 엔드포인트가 없다) | `CountryCodeResponse` — 국가 코드 전체 목록을 관리자 화면에 내려주는 응답 DTO 존재 |

## 관계도

```mermaid
graph TD
    subgraph domestic["국내 공연 (KOPIS)"]
        KOPIS["KOPIS API 응답<br/>한글 지역명 (예: '서울특별시')"]
        KOPIS -->|"Area.resolveFromKoreanName()<br/>모르면 ETC 폴백 + 경고 로그"| Area["Area (18개)<br/>SEOUL·BUSAN·...·ETC"]
        Area -->|"Region.from(area)"| Region["Region (17개)<br/>SEOUL·BUSAN·...·GWANGJU_JEONNAM(통합)·...·ETC"]
        Area --> PerfArea["Performance.area 컬럼"]
        Region --> PerfRegion["Performance.region 컬럼<br/>(area로부터 파생돼 함께 저장)"]
        Region --> PPR["PerformancePageRequest.region<br/>(목록 필터 파라미터)"]
    end

    subgraph overseas["해외 공연 (Ticketmaster)"]
        TM["Ticketmaster API 응답<br/>ISO country code (예: 'US')"]
        TM -->|"CountryCode.fromCode()<br/>모르면 null(예외 없음)"| CC["CountryCode (약 80개)<br/>US·GB·DE·...·EU(가상)·ETC"]
        CC -->|"CountryTag.from(code)"| CT["CountryTag (4개)<br/>US·GB·EU·ETC"]
        CC --> OPCountry["OverseaPerformance.country 컬럼"]
        CT --> OPTag["OverseaPerformance.countryTag 컬럼<br/>(country로부터 파생돼 함께 저장)"]
        CT --> OPR["OverseaPageRequest.countryTag<br/>(목록 필터 파라미터)"]
        CT --> KW2["KeywordType.OVERSEA<br/>(US/GB/EU/ETC 전부)"]
        CT --> ACD["AutoCompleteData.countryTag<br/>(자동완성 문서 필드)"]
    end

    PT["favorite.PerformanceType<br/>PERFORMANCE / OVERSEA"] -.공통 판별자 — 즐겨찾기·자동완성이<br/>둘 중 어느 체계를 볼지 결정.-> domestic
    PT -.-> overseas
```

## 왜 이런 2단 구조인가

두 체계 다 "데이터 원산지 그대로의 세분 값"과 "사람이 목록 화면에서 고를 수 있는 필터 값"을 분리해
둔 것이다. `Area`/`CountryCode`는 KOPIS·Ticketmaster가 실제로 내려주는 값을 그대로 보존해서 원본
데이터 손실 없이 저장하는 역할이고, `Region`/`CountryTag`는 그걸 필터 UI에 노출하는 값이다. 세분
값 하나가 바뀌어도(`Area.from(area)`/`CountryTag.from(code)`의 매핑 분기만 고치면) 필터 값 쪽
스키마·API 계약은 그대로 유지된다.

다만 두 체계가 "얼마나 뭉치는지"는 서로 다르다 — `CountryTag`는 여전히 82개 `CountryCode`를 4개
굵은 그룹(US/GB/EU/ETC)으로 뭉치는 반면, `Region`은 아래 변경 이력 이후로는 `Area`와 광주·전남
한 쌍만 빼고 거의 1:1이다. 즉 국내는 "그룹핑"보다는 "표시 이름을 필터 계약과 분리해 두는 계층"에
더 가까운 셈이다.

### 변경 이력 — Region이 8개 광역권에서 시/도 단위로 바뀜 (task.md 추가 지시 1번)

이 문서를 처음 작성할 때는 `Region`이 `CAPITAL`/`CHUNGCHEONG`/`YEONGNAM`/`HONAM`(+ `GANGWON`/
`JEJU`/`DAEHAKRO`/`ETC`) 8개 광역권으로 여러 시/도를 묶는 진짜 "그룹핑" 값이었다. 이후 개별
시/도 단위로 필터링해야 하는 요구가 생겨, `Region` 값 자체를 `Area`와 거의 1:1로 재구성했다 —
유일한 예외가 `GWANGJU_JEONNAM`(광주광역시+전라남도 통합, 지리적으로 광주가 전남에 둘러싸여
있어 둘을 분리해 보여줄 실익이 적다는 판단)이다. 결과적으로 시/도 16개 + `DAEHAKRO` + `ETC` =
18개였고, 이후 대학로를 장르(`GenreType.DAEHAKRO`)로 합치며 `DAEHAKRO`를 빼 17개가 됐다
(094 changelog가 대학로 장르를 붙이고, 공연 지역은 기동 시 백필이 다시 채운다 — 아래 흐름).

```
앱 기동 (ApplicationRunner)
        │
        ▼
DaehakroAreaBackfillRunner.run()
  JDBC: SELECT id, kopis_id FROM performance WHERE area/region = 'DAEHAKRO'
  └─ 대상 없음 → 즉시 종료
        │
        ▼ 대상마다
  ├─ kopis_id 없음(창작자 공연) → SEOUL
  ├─ KOPIS 상세 /pblprfr/{kopisId} (KopisApiRateLimiter) → Area.resolveFromKoreanName(area)
  └─ 상세 조회 실패 → ETC (다음 수집 때 fillAreaIfUnknown()이 다시 채움)
        │
        ▼
  JDBC: UPDATE performance SET area, region = Region.from(area)
```

- `DaehakroAreaBackfillRunner` — enum으로 못 읽는 옛 DAEHAKRO 지역을 JDBC로 찾아 KOPIS 상세 지역으로 다시 채우는 일회성 백필

기존 8개 값(`CAPITAL` 등)은 더 이상 존재하지 않는 breaking change라, `performance.region`
컬럼에 남아있던 옛 값은 `079-remap-region-to-province-level.sql`이 같은 행의 `area` 값을 기준으로
`Region.from(Area)`와 동일한 규칙으로 재계산해 백필했다(041번 changelog가 area/region 값을
한글→영문으로 바꿀 때와 같은 방식). `PerformancePageRequest.region`/`AdminPerformanceListRequest.
region`/`FavoriteRepositoryAdvance`의 region 필터 파라미터를 쓰는 클라이언트는 새 값 체계에
맞춰 함께 갱신되어야 한다.

## 대응되지 않는 지점 (비일관성)

같은 패턴을 두 번 독립적으로 구현하다 보니 세부 구현이 완전히 대칭은 아니다 — 이번 정리에서
발견됐지만 이번 세션의 task.md 범위(4번, `Area.resolveFromKoreanName` 중복 제거) 밖이라 코드는
건드리지 않았고 기록만 남긴다.

- **모르는 값 처리 방식이 다르다**: `Area`는 "예외를 던지는 엄격한 버전(`fromKoreanName`)"과
  "ETC로 폴백하는 관대한 버전(`resolveFromKoreanName`)"을 나눠 두고 배치 수집 경로
  (`Performance.updatePerformanceIfExist`, `PerformanceJdbcRepository.bulkInsert`)는 항상 후자를
  쓰는 반면, `CountryCode.fromCode()`는 애초에 예외를 던지지 않고 항상 `null`을 반환한다 — 즉
  해외 쪽엔 "엄격한 버전"이 없다. `TicketmasterDetailItemProcessor`가 `null`을 그대로
  `OverseaPerformance.country`에 넘기는지, 별도로 `ETC`로 치환하는지는 이 문서 작성 시점에
  확인하지 않았다.
- **관리자용 값 목록 조회 API 유무가 다르다**: 해외는 `CountryCodeResponse`로 전체 국가 코드
  목록을 관리자 화면에 내려주는 응답 DTO가 있는데, 국내는 `Area`/`Region` enum 값 자체를 그대로
  노출하는 대응 엔드포인트가 없다(Swagger의 enum 스키마로만 노출됨).
- **자동완성 문서에 실리는 필드가 다르다**: `AutoCompleteData`는 해외 공연 문서에는
  `countryTag`를 싣지만 국내 공연 문서에는 지역 관련 필드를 아예 싣지 않는다 — 자동완성 결과를
  지역/국가로 다시 필터링하려는 시도가 생긴다면 국내 쪽엔 필드 추가가 먼저 필요하다.

# 지역/국가 관련 Enum 관계도

> 관련 코드: `performance.dto.Area`/`Region`(국내), `performance.overseas.domain.CountryCode`/`CountryTag`(해외), `favorite.PerformanceType`(두 체계 중 어느 쪽인지 판별)

## 개요

| 항목 | 값 |
|---|---|
| 국내 세분 값 | `Area` — 18개 지역 + `ETC` = 19개 |
| 국내 필터 값 | `Region` — 16개 지역 + `ETC` = 17개 |
| 해외 세분 값 | `CountryCode` — 83개 국가 + `EU`(가상) + `ETC`(가상) = 85개 |
| 해외 필터 값 | `CountryTag` — `US`/`GB`/`EU`/`ETC` 4개 고정 |
| 공통 구조 | 세분 값(원본 보존) → 필터 값(화면 노출)으로 2단 분리. 세분 값 매핑만 고치면 필터 값 쪽 스키마·API 계약은 그대로 유지됨 |
| 국내/해외 판별자 | `favorite.PerformanceType`(`PERFORMANCE`/`OVERSEA`) — 즐겨찾기·자동완성이 두 체계 중 어느 쪽을 볼지 결정 |

## 한눈에 비교

| | 국내 (KOPIS) | 해외 (Ticketmaster) |
|---|---|---|
| 세분 값 enum | `Area` — KOPIS 행정구역 18개(`GWANGJU`/`JEONNAM`/`JEONNAM_GWANGJU` 3개가 별도 값) + `ETC` | `CountryCode` — ISO 국가 83개 + `EU`(가상 그룹) + `ETC` |
| 필터 값 enum | `Region` — 시/도 단위 16개(`GWANGJU_JEONNAM` 하나가 `Area` 3개를 묶음) + `ETC` | `CountryTag` — `US`/`GB`/`EU`/`ETC` 4개(굵은 그룹핑 유지) |
| 세분 → 그룹 변환 | `Region.from(Area)` (static) | `CountryTag.from(CountryCode)` (static) |
| 역변환 | `Region.toArea()` — `GWANGJU_JEONNAM`만 대표값 `Area.GWANGJU`로 고정, 나머지는 `valueOf` | 없음(`CountryTag`→`CountryCode` 역변환 메서드 없음) |
| 외부 원시값 → 세분 값 | `Area.fromKoreanName(String)` 불일치 시 예외(단 입력이 `null`이면 예외 없이 `ETC`) / `Area.resolveFromKoreanName(String)` 예외를 잡아 `ETC`+경고 로그(배치 수집 경로는 항상 이쪽 사용) | `CountryCode.fromCode(String)` 불일치·`null`·공백 모두 예외 없이 `null` 반환 — "엄격 버전" 없음 |
| 모르는 값의 최종 저장값 | `ETC`(배치가 항상 `resolveFromKoreanName` 사용) | `null` — `TicketmasterDetailItemProcessor`가 `CountryCode.fromCode()` 결과를 그대로 넘기고, `CountryTag.from(null)`도 `null` 반환 |
| 엔티티 저장 컬럼 | `Performance.area` + `Performance.region`(area로부터 파생돼 함께 저장) | `OverseaPerformance.country` + `OverseaPerformance.countryTag`(동일 패턴, 둘 다 nullable) |
| 목록 조회 필터 파라미터 | `PerformancePageRequest.region: Region` | `OverseaPageRequest.countryTag: CountryTag` |
| 검색 키워드(`KeywordType`) | 전용 타입 없음 — `GENRE` 키워드의 `DAEHAKRO`(조회는 `genre=DAEHAKRO`) | `OVERSEA` — `SearchKeywordInitializer`가 `CountryTag.values()` 4개 전부 시드 |
| 자동완성(`AutoCompleteData`) | 지역 필드 없음 | `countryTag: CountryTag` 필드로 실림(국내 문서는 항상 `null`) |
| 관리자 조회용 값 목록 API | 없음(Swagger enum 스키마로만 노출) | `CountryCodeResponse` — 국가 코드 전체 목록 응답 DTO 존재 |
| `Area`/`Region` 외 다른 테이블 적용 | `member.region`/`order_member_snapshot.region`/`user_log.region` — 전부 `Region` 체계, `area` 원본 보존 컬럼은 `Performance`에만 있음 | 없음(`country`/`countryTag`는 `OverseaPerformance`에만 존재) |

## 1. 국내 — `Area` → `Region` 흐름

```
KOPIS 응답 (한글 지역명, 예: '서울특별시')
        │
        ▼
Area.resolveFromKoreanName(한글명)         ← 배치 수집 경로(bulkInsert 등)는 항상 이 버전 사용
  ├─ 일치 → Area(19개 중 1)
  └─ 불일치 → Area.ETC + warn 로그
        │
        ▼
Performance.applyArea(area)
  ├─ this.area = area                     ← KOPIS 원본 세분값 보존(이 필드만 보존 목적)
  └─ this.region = Region.from(area)      ← 필터용 값으로 파생
        │
        ├─▶ Performance.area 컬럼
        └─▶ Performance.region 컬럼 ──▶ PerformancePageRequest.region 필터
                                     ──▶ FavoriteRepositoryAdvance region 필터
```

| `Region.from(Area)` 분기 | 결과 |
|---|---|
| `GWANGJU` / `JEONNAM` / `JEONNAM_GWANGJU` | `GWANGJU_JEONNAM` |
| `null` | `ETC` |
| 그 외 17개 | 같은 이름의 `Region` 값(1:1) |

**관련 컴포넌트**
- `Area.resolveFromKoreanName` — KOPIS 미지원 지역명을 배치 전체 실패 대신 `ETC`로 흡수
- `Performance.applyArea` — `area`/`region` 두 컬럼을 한 번에 채우는 유일한 진입점

## 2. 해외 — `CountryCode` → `CountryTag` 흐름

```
Ticketmaster 응답 (ISO country code, 예: 'US')
        │
        ▼
CountryCode.fromCode(코드)
  ├─ 일치 → CountryCode(85개 중 1)
  └─ 불일치/null/공백 → null                 ← 예외 없음, ETC 폴백 없음
        │
        ▼
new OverseaPerformance(..., country, ...)
  ├─ this.country = country                    ← null이면 null 그대로 저장
  └─ this.countryTag = CountryTag.from(country) ← country가 null이면 countryTag도 null
        │
        ├─▶ OverseaPerformance.country 컬럼(nullable)
        └─▶ OverseaPerformance.countryTag 컬럼(nullable) ──▶ OverseaPageRequest.countryTag 필터
                                                           ──▶ KeywordType.OVERSEA 키워드(4개 시드)
                                                           ──▶ AutoCompleteData.countryTag 필드
```

| `CountryTag.from(CountryCode)` 분기 | 결과 |
|---|---|
| `null` | `null` |
| `US` | `US` |
| `GB` | `GB` |
| `EU_COUNTRIES`(`DE`/`IE`/`DK`/`BE`/`PL`/`CZ`/`AT`, 7개) | `EU` |
| 그 외(74개) | `ETC` |

**관련 컴포넌트**
- `TicketmasterDetailItemProcessor` — `CountryCode.fromCode()`의 `null`을 치환 없이 그대로 `OverseaPerformance` 생성자에 전달
- `CountryCodeResponse` — 관리자 화면에 `CountryCode` 전체 목록을 내려주는 응답 DTO(국내 대응 API 없음)

## 3. 대학로 지역 백필 (일회성, 현재 비활성)

```
앱 기동 (ApplicationRunner)   ※ @Component 주석 처리 — 대상 소진으로 현재 비활성
        │
        ▼
DaehakroAreaBackfillRunner.run()
  JDBC: SELECT id, kopis_id FROM performance WHERE area = 'DAEHAKRO' OR region = 'DAEHAKRO'
  └─ 대상 없음 → 즉시 종료
        │
        ▼ 대상마다
  ├─ kopis_id 없음(창작자 공연) → Area.SEOUL
  ├─ KOPIS 상세 /pblprfr/{kopisId} 조회 성공 → Area.resolveFromKoreanName(상세 area)
  │    상세 area 없음/빈 값 → Area.ETC
  └─ 상세 조회 실패(예외) → Area.ETC
        │
        ▼
  JDBC: UPDATE performance SET area=?, region=Region.from(area) WHERE id=?
```

**관련 컴포넌트**
- `DaehakroAreaBackfillRunner` — `094-move-daehakro-from-region-to-genre.sql`이 대학로를 장르로 옮긴 뒤, `DAEHAKRO`로 남은 지역값을 KOPIS 상세로 재조회해 채우는 일회성 백필. 대상을 모두 처리한 뒤 `@Component`를 주석 처리해 비활성화됨

## 데이터 모델

| 테이블.컬럼 | 값 enum | 비고 |
|---|---|---|
| `performance.area` | `Area` | KOPIS 원본 세분값을 보존하는 유일한 컬럼 |
| `performance.region` | `Region` | `area`로부터 파생, 목록 필터용 |
| `member.region` | `Region` | 회원 선호 지역. `079` changelog에서 컬럼명을 `area`→`region`으로 바꾸고 값도 재계산 |
| `order_member_snapshot.region` | `Region` | 주문 시점 회원 스냅샷, 상동 |
| `user_log.region` | `Region` | 행동 로그, 상동. `meta_data` JSON의 `filterRegion`/`performanceRegion` 값도 같은 체계 |
| `oversea_performance.country` | `CountryCode` | nullable |
| `oversea_performance.country_tag` | `CountryTag` | nullable, `country`로부터 파생 |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `performance/dto/Area.java` | 국내 세분 값(19개), `fromKoreanName`/`resolveFromKoreanName` |
| `performance/dto/Region.java` | 국내 필터 값(17개), `from(Area)`/`toArea()` |
| `performance/Performance.java` | `area`/`region` 컬럼, `applyArea()` |
| `performance/dto/request/PerformancePageRequest.java` | 목록 조회 `region` 필터 파라미터 |
| `performance/overseas/domain/CountryCode.java` | 해외 세분 값(85개), `fromCode`/`fromCountryName`/`fromJson` |
| `performance/overseas/domain/CountryTag.java` | 해외 필터 값(4개), `from(CountryCode)` |
| `performance/overseas/domain/OverseaPerformance.java` | `country`/`countryTag` 컬럼 |
| `performance/overseas/dto/OverseaPageRequest.java` | 목록 조회 `countryTag` 필터 파라미터 |
| `performance/overseas/dto/CountryCodeResponse.java` | 관리자용 국가 코드 전체 목록 응답 |
| `app/.../performance/overseas/batch/TicketmasterDetailItemProcessor.java` | Ticketmaster 상세 처리, `CountryCode.fromCode()` 결과를 그대로 저장 |
| `app/.../performance/batch/DaehakroAreaBackfillRunner.java` | 대학로 지역 일회성 백필(현재 비활성) |
| `admin/dto/KeywordType.java` | `GENRE`/`FREE`/`OVERSEA` |
| `app/.../admin/SearchKeywordInitializer.java` | `OVERSEA` 키워드로 `CountryTag.values()` 4개 시드, `GENRE` 키워드로 `DAEHAKRO` 포함 |
| `performance/dto/AutoCompleteData.java` | 자동완성 색인 데이터, `countryTag` 필드 |
| `favorite/PerformanceType.java` | 국내/해외 판별자 |
| `favorite/repository/FavoriteRepositoryAdvance.java` | 즐겨찾기 목록의 `region`/`countryTag` 필터 |
| `db/changelog/changes/041-migrate-area-region-values-to-english.sql` | `area`/`region` 값 한글→영문 전환 |
| `db/changelog/changes/079-fix-api-branch-schema-changes.sql` | `Region` 재구성 백필 + `member`/`order_member_snapshot`/`user_log`의 `area`→`region` 컬럼명·값 전환 |
| `db/changelog/changes/094-move-daehakro-from-region-to-genre.sql` | 대학로를 지역에서 장르로 이전 |
| `db/changelog/changes/095-remove-isdaehakro-search-keyword.sql` | 중복된 대학로 전용 검색 키워드 제거 |

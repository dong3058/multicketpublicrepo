# 휴일 시스템 (Holiday)

> 파일 위치: `docs/HOLIDAY_FLOW.md`
> 관련 코드: `com.yeogong.demo.holiday.*`, `com.yeogong.demo.settlement.{KoreanBusinessDayChecker,SettlementDateCalculator}`
> 설계 이유(공공데이터포털 serviceKey 이중 인코딩 회피, holiday 행 없음의 두 가지 의미)는 `HolidayApiClient`/`PublicHolidayCalendar`/`Holiday`의 클래스 주석에 있다.

## 개요

| 항목 | 값 |
|---|---|
| 외부 API | 공공데이터포털 특일 정보(`SpcdeInfoService/getRestDeInfo`), `holiday.base-url`/`holiday.service-key`(환경변수 `HOLIDAY_API_KEY`) |
| 적재 스케줄 | 매일 00:05 cron + `ApplicationReadyEvent`(기동 직후), 올해·내년 2개 연도 |
| L1 캐시 | Caffeine, `PublicHolidayCalendar` 내부, TTL 24시간, 최대 3650건 |
| 정산 영업일 | 주말 + 노동절(5/1 하드코딩) + `PublicHolidayCalendar` 판정 공휴일 |
| 정산 예정일 | 마지막 회차일 다음날부터 영업일 7일째(`SettlementDateCalculator.SETTLEMENT_BUSINESS_DAYS`) |
| 회차 후보 미리보기 기간 상한 | 366일(`EnableDatePreviewService.MAX_RANGE_DAYS`) |

## 1. 공휴일 적재

진입점: `HolidaySyncScheduler.syncYears()`(`@Scheduled(cron = "0 5 0 * * *")` + `@EventListener(ApplicationReadyEvent.class)`)

```
HolidaySyncScheduler.syncYears()
        │  올해, 내년 각각 syncYear(year) 호출
        ▼
HolidaySyncScheduler.syncYear(year)
        │
        ▼
HolidaySyncService.isSynced(year) ── true ──▶ 건너뜀
        │ false
        ▼
HolidayApiClient.fetchHolidays(year)
        │  isHoliday=N 항목 제외, 빈 Map이면 적재하지 않고 다음 실행에 재시도
        ▼
┌─────────────────────────────────────────────────────┐
│ HolidaySyncService.saveYear(year, holidays) [@Transactional]
│   ├─ HolidayPort.findByHolidayDateBetweenOrderByHolidayDateAsc(연초,연말)  이미 있는 날짜 조회
│   ├─ HolidayPort.saveAll(신규분만)       → HolidayRepository.saveAll
│   └─ HolidayPort.save(HolidayYearSync.of(year)) → HolidayYearSyncRepository.save
└─────────────────────────────────────────────────────┘
```

| 결정 | 내용 |
|---|---|
| 재시도 | API 호출 실패·빈 응답 모두 적재 완료로 남기지 않아 다음 스케줄에서 같은 연도를 다시 시도 |
| 중복 방지 | 이미 저장된 날짜는 `saveYear` 안에서 걸러 `uq_holiday_holiday_date` 유니크 제약 위반을 피함 |

**관련 컴포넌트**
- `HolidayApiClient.fetchHolidays` — 연 단위 조회만 담당, 상태 없음
- `HolidaySyncService` — 공휴일 저장 + 연 단위 적재 완료 표시를 한 트랜잭션으로 처리
- `HolidayPersistenceAdapter` — `HolidayPort` 구현체, `HolidayRepository`/`HolidayYearSyncRepository`를 감쌈

## 2. 휴일 판정

진입점: `PublicHolidayCalendar.check(date)`

```
PublicHolidayCalendar.check(date)
        │
        ├─ 토/일 ──▶ HolidayInfo(true, "주말")                 L1 캐시·DB 안 탐
        │
        ▼
L1 Caffeine 캐시 (24시간, 최대 3650건)
        │ miss
        ▼
PublicHolidayCalendar.lookup(date)
        │
        ▼
HolidayPort.findByHolidayDate(date)
  ├─ 행 있음 ──▶ HolidayInfo(true, holidayName)                  캐싱
  └─ 행 없음 ──▶ HolidayPort.existsBySyncYear(date.getYear())
                   ├─ true  ──▶ HolidayInfo(false, null) 캐싱     그 해 적재 완료 → 휴일 아님 확정
                   └─ false ──▶ null 반환, 캐싱 안 함              적재 전이라 다음 조회 때 재확인
```

**관련 컴포넌트**
- `PublicHolidayCalendar` — 주말 로컬 판정 + L1 캐시 → `HolidayPort` 조회
- `HolidayInfo` — `record(boolean isHoliday, String holidayName)`

## 3. 정산 영업일 판정 / 정산 예정일 계산

진입점: `SettlementDateCalculator.calculateSettlementDate(lastRoundDate)`(정산 흐름 전체는 `SETTLEMENT_FLOW.md`)

```
SettlementDateCalculator.calculateSettlementDate(lastRoundDate)
        │  cursor = lastRoundDate + 1일부터 1일씩 전진
        ▼
KoreanBusinessDayChecker.isBusinessDay(cursor)
  ├─ 토/일 ──▶ false
  ├─ 5/1(노동절, MonthDay 하드코딩) ──▶ false
  └─ 그 외 ──▶ !PublicHolidayCalendar.check(cursor).isHoliday()
        │
        ▼
영업일 누적 카운트 == 7 ──▶ 그 날짜를 정산 예정일로 반환
```

| 결정 | 내용 |
|---|---|
| 노동절 하드코딩 이유 | 공공데이터포털 특일 정보는 관공서 공휴일(대통령령) 기준이라 노동절 미포함 — 은행 휴무일인 노동절만 별도 처리 |
| `resolvePayDate(settlementDate, today)` | 정산 예정일이 지났거나 오늘이면 내일 이후 첫 영업일로 미뤄 이니시스 "익일지급"에 과거·당일 날짜를 보내지 않음 |

**관련 컴포넌트**
- `KoreanBusinessDayChecker.isBusinessDay` — 주말/노동절/`PublicHolidayCalendar` 종합 판정, `SettlementDateCalculator` 전용
- `SettlementDateCalculator` — 정산 예정일·이니시스 지급일자(`resolvePayDate`) 계산

## 4. 회차 후보 날짜 미리보기 (저장 없음)

진입점: `POST /creator/enable-dates/preview`

```
POST /creator/enable-dates/preview
        ▼
CreatorController.previewEnableDates(request)
        ▼
EnableDatePreviewService.preview(request)
  ├─ 기간 검증: to < from ──▶ 예외 / (to-from) > 366일 ──▶ 예외
  ├─ WeekdayDateCalculator.calculateInRange(schedules, from, to)  dayMask(월=1~일=64) x 시각 전개, 중복 제거·오름차순
  └─ 각 일시에 PublicHolidayCalendar.check(date) 부착
        ▼
List<EnableDatePreviewItem>(enableDate, isHoliday, holidayName) ──▶ 클라이언트가 등록할 enableDate만 골라 기존 등록 API로 전송
```

**관련 컴포넌트**
- `EnableDatePreviewService` — 등록 전 회차 후보 계산(저장 없음)
- `WeekdayDateCalculator.calculateInRange` — 요일 bitmask/시각을 실제 일시 목록으로 전개

## 데이터 모델

### `holiday`

| 컬럼 | 설명 |
|---|---|
| `holiday_date` | 공휴일 날짜. 유니크(`uq_holiday_holiday_date`) |
| `holiday_name` | 공휴일명 |

공휴일인 날짜만 행으로 남는다 — 평일·주말은 저장하지 않음(주말은 `PublicHolidayCalendar`가 요일로 직접 판정).

### `holiday_year_sync`

| 컬럼 | 설명 |
|---|---|
| `sync_year` | 적재 완료된 연도. 유니크(`uq_holiday_year_sync_sync_year`) |

행 존재 = 그 해 `holiday` 적재 완료. `holiday`에 행이 없을 때 "공휴일 아님"과 "아직 적재 전"을 구분하는 용도.

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `holiday/Holiday.java` | 공휴일 날짜 엔티티 |
| `holiday/HolidayYearSync.java` | 연 단위 적재 완료 표시 엔티티 |
| `holiday/HolidayInfo.java` | 휴일 판정 결과 `record` |
| `holiday/HolidayRepository.java`, `HolidayYearSyncRepository.java` | JPA 저장소 |
| `holiday/port/HolidayPort.java` | out port — 서비스는 이 인터페이스만 의존 |
| `holiday/adapter/HolidayPersistenceAdapter.java` | `HolidayPort` 구현(JPA 저장소를 감쌈) |
| `holiday/HolidaySyncService.java` | 공휴일 저장 + 연 단위 적재 완료 표시(§1) |
| `holiday/PublicHolidayCalendar.java` | 휴일 판정 — 주말 로컬 판정 + L1 캐시 + DB(§2) |
| `holiday/dto/HolidayApiResponse.java`, `HolidayItem.java` | 공공데이터포털 XML 응답 매핑 |
| `app/.../holiday/HolidaySyncScheduler.java` | 적재 스케줄 트리거(§1) |
| `infra/.../holiday/HolidayApiClient.java` | 공공데이터포털 API 호출 |
| `settlement/KoreanBusinessDayChecker.java` | 정산 영업일 판정(§3) |
| `settlement/SettlementDateCalculator.java` | 정산 예정일·지급일자 계산(§3) |
| `performance/WeekdayDateCalculator.java` | 요일 bitmask → 일시 전개(§4) |
| `performance/service/EnableDatePreviewService.java` | 회차 후보 미리보기(§4) |
| `performance/dto/request/EnableDatePreviewRequest.java`, `EnableDatePreviewScheduleRequest.java` | 미리보기 요청 DTO |
| `performance/dto/response/EnableDatePreviewItem.java` | 미리보기 응답 DTO |
| `app/.../creator/controller/CreatorController.java` (`previewEnableDates`) | `POST /creator/enable-dates/preview` |
| `db/changelog/changes/084-create-holiday.sql` | `holiday`/`holiday_year_sync` 테이블 생성 |

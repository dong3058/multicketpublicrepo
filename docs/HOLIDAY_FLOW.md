# 휴일 시스템 / 회차 후보 날짜 미리보기

## 공휴일 적재 (매일 00:05 + 기동 직후)

```
HolidaySyncScheduler.syncYears()
  │  올해, 내년 각각
  ▼
HolidaySyncService.isSynced(year)  ── true ──▶ 건너뜀
  │ false
  ▼
HolidayApiClient.fetchHolidays(year)
  │  빈 결과면 적재 안 함
  ▼
HolidaySyncService.saveYear(year, holidays)
  ├─ HolidayRepository.saveAll(...)            공휴일 날짜만 holiday에 저장
  └─ HolidayYearSyncRepository.save(...)       같은 트랜잭션에서 적재 완료 표시
```

## 휴일 판정 (주말은 저장 안 함)

```
PublicHolidayCalendar.check(date)
  ├─ 토/일 ──▶ HolidayInfo(true, "주말")            DB/캐시 안 탐
  ▼
  L1 Caffeine 캐시 (24h, 최대 3650건)
  │ miss
  ▼
  HolidayRepository.findByHolidayDate(date)
  ├─ 행 있음 ──▶ HolidayInfo(true, 공휴일명)
  └─ 행 없음 ──▶ HolidayYearSyncRepository.existsBySyncYear(year)
                   ├─ true  ──▶ HolidayInfo(false, null) 캐싱
                   └─ false ──▶ 휴일 아님 응답 (캐싱 안 함)
```

## 회차 후보 날짜 미리보기 (저장 없음)

```
POST /creator/enable-dates/preview
  ▼
CreatorController.previewEnableDates(request)
  ▼
EnableDatePreviewService.preview(request)
  ├─ 기간 검증 (종료일 >= 시작일, 최대 366일)
  ├─ WeekdayDateCalculator.calculateInRange(schedules, from, to)   요일 bitmask x 시각 전개
  └─ PublicHolidayCalendar.check(date)                             회차별 휴일 여부/이름 부착
  ▼
List<EnableDatePreviewItem>  ──▶ 클라이언트가 등록할 enableDate만 골라 기존 등록 API로 전송
```

## 관련 컴포넌트

- `HolidayApiClient`: 공공데이터포털 특일 정보 API를 연 단위로 조회 (조회만, 상태 없음)
- `HolidaySyncScheduler`: 올해/내년 공휴일 적재를 트리거
- `HolidaySyncService`: 공휴일 저장과 연 단위 적재 완료 표시를 한 트랜잭션으로 처리
- `PublicHolidayCalendar`: 주말 로컬 판정 + L1 캐시 → DB 조회
- `Holiday` / `HolidayYearSync`: 공휴일 날짜 / 연 단위 적재 완료 표시 엔티티
- `KoreanBusinessDayChecker`: 정산 영업일 판정 (주말 + 노동절 + `PublicHolidayCalendar`)
- `EnableDatePreviewService`: 등록 전 회차 후보 계산 (저장 없음)
- `WeekdayDateCalculator`: 요일 bitmask/시각을 실제 일시로 전개

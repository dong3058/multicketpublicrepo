# 연극제·축제 묶음 흐름

KOPIS 축제 공연(FESTIVAL 장르)을 같은 축제·같은 연도 단위 카드(`festival_group`)로 묶어 연극제·축제 탭에 보여준다.
KOPIS는 축제 식별자를 주지 않아(축제 여부 Y/N뿐) 공연명에서 축제명을 뽑아 묶는다.

## 묶음 재계산 (매일, KOPIS 수집 배치 마지막 단계)

```
kopisFetchJob
  │  play/musical/kids/festival 목록 수집 → 상세 수집
  │    기존 공연은 Performance.updatePerformanceIfExist로 갱신, 공연명(title)은 덮어쓰지 않음
  ▼
festivalGroupStep → FestivalGroupingService.regroup(오늘)
  │
  ├─ 대상: 작년 1월 1일 이후 시작, 삭제 안 됨, FESTIVAL 장르(blocked=false)
  │
  ├─ 관리자가 소속을 정한 공연(festival_group_pinned)은 키 계산 없이 지금 묶음에 그대로 둠
  │
  ├─ 나머지 공연마다 묶음 키 계산 (FestivalGroupKey)
  │    ├─ 고유 축제명 먼저: SPAF, ST-NOVA (대소문자·하이픈·공백 무시)
  │    ├─ 아니면 가장 먼저 나오는 키워드까지가 축제명 (같은 위치면 긴 키워드)
  │    │    키워드: festival, 페스티벌, 연극잔치, fest, 연극제, 프린지, 예술제, 페스타, 축제
  │    ├─ 앞쪽 "제N회"는 회차로 떼어냄
  │    ├─ 키 = 공백 제거·소문자 축제명 + "_" + 시작 연도   예) 서울미래연극제_2026
  │    └─ 축제명이 없으면 "P:공연id" (혼자 묶여 개별 공연으로 노출)
  │
  ├─ 키별 묶음 행 조회, 없으면 생성
  ├─ performance.festival_group_id가 바뀐 공연만 JDBC 일괄 UPDATE
  ├─ 묶음별 카드 값 재계산 (FestivalGroupSnapshot, 소속이 정해진 공연 포함)
  │    이름=가장 긴 축제명, 회차=가장 많이 나온 회차, 기간=최소 시작~최대 종료,
  │    대표 포스터=종료일이 가장 늦은 공연(동률이면 먼저 저장된 공연), 공연 수
  └─ 이번에 공연이 하나도 안 들어온 기존 묶음은 공연 수 0으로 (목록에서 빠짐)
```

## 사용자 조회

```
GET /api/v1/festivals   (페이지 없이 전체 — 카드 수가 많지 않음)
  │  FestivalCardCacheService (Caffeine, 키=오늘 날짜) — 노출 기준이 자정 단위라 그날 카드 전체를 한 번만 읽음
  │    ├─ 날짜가 바뀌면 새 키로 다시 읽음
  │    ├─ 재계산·숨기기·합치기·공연 소속 변경 커밋 뒤 outbox(FESTIVAL_CARD_CACHE_EVICT)로 전체 무효화
  │    └─ 무효화가 닿지 않는 인스턴스도 10분 뒤 만료
  │  숨김 아님 + 공연 수 > 0 + 마지막 종료일 >= 오늘 (합치기로 비워진 카드는 공연 수 0이라 빠짐)
  │  시작일 순
  ├─ performanceCount >= 2 → 축제 카드 (label: 회차 있으면 "제N회 축제명", 없으면 "연도 축제명")
  └─ performanceCount == 1 → singlePerformanceId로 공연 한 건 노출

GET /api/v1/festivals/{groupId}/performances?cursorStartAt&cursorId&size
  │  없는 카드·숨긴 카드는 404, 합치기로 비워진 카드는 빈 목록 (대상 카드로 따라가지 않음)
  └─ 종료 안 된 공연만 (시작 일시, id) 순 커서 — 공연중은 시작일 <= 오늘, 공연예정은 >= 내일이라
     시작 일시 순이 곧 공연중(ONGOING) → 공연예정(UPCOMING), 각각 시작일 순
```

## 관리자

```
GET   /api/v1/admin/festivals?cursorId&size   숨긴 카드 포함 목록 (id 내림차순 커서)
PATCH /api/v1/admin/festivals/{id}/hidden     숨기기/다시 보이기 (재계산 뒤에도 유지)
POST  /api/v1/admin/festivals/{id}/merge      {id} 카드의 공연을 모두 targetGroupId 카드로 옮김
  │  FestivalGroupService.merge → 공연 소속만 변경 (카드끼리 합치지 않음)
  │  ├─ 옮기는 공연마다 FestivalGroup.retitle로 공연명 교체 (move와 같은 기준, 바뀐 공연명 255자 초과 400)
  │  │    target 카드 이름이 묶음 키의 축제명과 다르면 공연명 그대로
  │  ├─ 소속 이동 + 공연명 갱신 (아직 source 카드에 있는 공연만 공연명 변경)
  │  ├─ 옮긴 공연은 소속 확정(festival_group_pinned)
  │  ├─ 두 카드 값 재계산 → 다음 재계산에도 옮긴 소속 유지
  │  └─ 공연명이 바뀐 공연만 outbox(PERFORMANCE_DETAIL_CACHE_EVICT)로 공연 상세 캐시 무효화

POST  /api/v1/admin/festivals/performances/{performanceId}/move      {targetGroupId}
  │  FestivalGroupService.movePerformance
  │  ├─ 이미 그 카드 소속이면 400, 축제 공연이 아니면 404
  │  ├─ FestivalGroup.retitle: 공연명의 축제명·회차를 대상 카드 것으로 교체 (바뀐 공연명 255자 초과 400)
  │  │    카드 이름이 묶음 키의 축제명과 다르면 공연명 그대로
  │  ├─ 소속·공연명 갱신이 0건이면(동시 변경) 409
  │  ├─ 옮기기 전·후 카드 값 재계산
  │  ├─ outbox(PERFORMANCE_DETAIL_CACHE_EVICT)로 공연 상세 캐시 무효화
  │  └─ 응답 {performanceId, festivalGroupId, title}
```

되돌리기 엔드포인트는 없다. 원래 카드로 다시 move 한다.
merge·move·숨기기는 커밋 뒤 outbox(FESTIVAL_CARD_CACHE_EVICT)로 카드 캐시를 무효화한다.

## 데이터 모델

| 컬럼 | 설명 |
|---|---|
| `performance.festival_group_pinned` | 관리자가 소속을 정한 공연, 재계산이 공연명으로 다시 묶지 않음 |

## 관련 컴포넌트

- `FestivalName` — 공연명에서 축제명·회차 추출, 카드 표시 이름 생성
- `FestivalGroupKey` — 축제명·연도로 묶음 키 생성
- `FestivalGroupSnapshot` — 묶음 내 공연들로 카드 값 계산
- `FestivalGroup` — 카드 엔티티 (숨김, 합치기 가드, 옮겨 온 공연의 공연명 교체)
- `FestivalPerformanceRow` — 축제 공연 한 건, 소속 확정 여부와 옮기기 검증
- `FestivalGroupingService` — 매일 묶음 재계산
- `FestivalGroupService` — 사용자 조회, 관리자 숨기기·합치기·공연 소속 변경
- `FestivalAdminController` — 관리자 카드 API
- `FestivalCardCacheService` — 탭 목록 L1 캐시 (날짜 키, 커밋 뒤 outbox로 무효화)
- `FestivalGroupQueryRepository` — 축제 공연 조회, 카드 목록, 묶음 연결 일괄 변경
- `BatchConfig.festivalGroupStep` — KOPIS 수집 잡의 마지막 단계
- `113-add-festival-group.sql` — `festival_group` 테이블, `performance.festival_group_id`
- `115-festival-performance-pinned-group.sql` — 이전 카드·소속 확정 컬럼 추가, `merged_into_group_id` 삭제
- `116-drop-performance-previous-festival-group.sql` — `previous_festival_group_id` 삭제

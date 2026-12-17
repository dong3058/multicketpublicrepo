# 연극제·축제 묶음 흐름

> 파일 위치: `docs/FESTIVAL_GROUP_FLOW.md`
> 관련 코드: `com.yeogong.demo.performance.festival.*`
> 설계 이유(왜 공연명에서 축제명을 뽑는지, 합치기를 카드 병합이 아니라 공연 소속 이동으로 한 이유)는 `FestivalName`/`FestivalGroup`/`FestivalGroupingService` 클래스 주석에 있다.

## 개요

| 항목 | 값 |
|---|---|
| 테이블 | `festival_group` |
| 묶음 대상 | 삭제 안 됨(`performance.deleted=false`) + `genre_association`에 `FESTIVAL` 장르(`blocked=false`) 연결된 공연 |
| 묶음 키 | `FestivalGroupKey.of` — 공백 제거·소문자 축제명 + `"_"` + 시작 연도(예: `서울미래연극제_2026`), 축제명 못 뽑으면 `P:공연id` |
| 재계산 트리거 | `kopisFetchJob` 마지막 단계 `festivalGroupStep`(매일) → `FestivalGroupingService.regroup` |
| 관리자 소속 고정 | `performance.festival_group_pinned=true`인 공연은 재계산이 키로 다시 묶지 않음(merge·move가 설정) |
| 숨김 유지 | `festival_group.hidden`은 묶음 행에 남아 재계산 뒤에도 유지 |

## 1. 묶음 재계산 — KOPIS 수집 배치 마지막 단계

진입점: `BatchConfig.festivalGroupStep`(`kopisFetchJob`: play→musical→kids→festival 목록 수집 → 상세 수집 → **festivalGroupStep**)

```
BatchConfig.festivalGroupStep
        │
        ▼
FestivalGroupingService.regroup(오늘)                              [@Transactional, 파티셔닝 없음]
        │
        ▼  since = (오늘 연도-1)-01-01 00:00
FestivalGroupQueryRepository.findFestivalPerformances(since)
  WHERE deleted=false, start_date >= since,
        EXISTS(genre_association: genreType=FESTIVAL, blocked=false)
        │
        ├─ isPinned() [festival_group_pinned=true && festival_group_id!=null]
        │     └─ 키 계산 없이 지금 festival_group_id 그대로 둠
        │
        └─ 나머지 → FestivalGroupKey.of(row)로 묶음 키 계산
              │
              ▼  키별 festival_group 조회, 없는 키만 FestivalGroup.create 신규 저장
              │
              ▼  공연별 festival_group_id가 바뀐 것만 모아
        FestivalGroupQueryRepository.updateFestivalGroupIds(변경분)
          UPDATE performance SET festival_group_id=? WHERE id=? AND festival_group_pinned=FALSE
        │
        ▼  묶음(키 묶음 + pinned 묶음)별로 모인 공연 목록마다
FestivalGroup.applySnapshot(FestivalGroupSnapshot.of(묶음 공연들))
        │
        ▼  공연 수>0이던 기존 묶음 중 이번에 하나도 안 들어왔고 festivalYear >= since.year인 것
FestivalGroup.clearPerformances()    performanceCount=0, representativePerformanceId=null (행은 남음)
        │
        ▼
OutboxEventPublisher.publish(FESTIVAL_CARD_CACHE_EVICT)
```

| 축제명 추출(`FestivalName.from`) 단계 | 규칙 |
|---|---|
| 고유 축제명 우선 | `SPAF`, `ST-NOVA` — 공백·하이픈·대소문자 무시하고 포함되면 바로 매치 |
| 키워드 매치 | `festival`/`페스티벌`/`연극잔치`/`fest`/`연극제`/`프린지`/`예술제`/`페스타`/`축제` 중 공연명에서 가장 먼저 나오는 것(같은 위치면 긴 키워드) |
| 회차 분리 | 축제명 앞 `"제N회"`는 `roundNo`로 떼어내 축제명에서 뺌 |
| 매치 없음 | `FestivalName.from` → `Optional.empty()` → 키는 `P:공연id` (혼자 묶여 개별 공연으로 노출) |

| 카드 값(`FestivalGroupSnapshot.of`) | 계산 |
|---|---|
| name | 묶음 내 `FestivalName.displayName` 중 가장 긴 것(동률이면 사전순) |
| roundNo | 묶음 내 가장 많이 나온 회차(동률이면 큰 값) |
| startDate / endDate | 최소 시작일 ~ (종료일, 없으면 시작일) 중 최댓값 |
| posterUrl / representativePerformanceId | `endOrStart()`가 가장 늦은 공연(동률이면 먼저 저장된 공연, id 오름차순) |

| 결정 | 내용 |
|---|---|
| 재계산 범위 밖 과거 묶음 보존 | `clearPerformances`는 `festivalYear >= since.year`인 묶음만 대상 — 조회 윈도 밖(더 오래된) 묶음은 공연이 하나도 안 잡혀도 그대로 둠 |
| 실패 시 재시도 | 트랜잭션 실패해도 앞 단계(공연 수집)는 이미 커밋됨 — 다음 날 배치가 다시 계산 |

**관련 컴포넌트**
- `FestivalName.from`/`replaceName`/`label` — 공연명 ↔ 축제명·회차 변환, 카드 표시 이름 생성
- `FestivalGroupKey.of` — 축제명·시작연도로 묶음 키 생성
- `FestivalGroupSnapshot.of` — 묶음 공연들로 카드 값 계산
- `FestivalGroupingService.regroup` — 매일 재계산 진입점, outbox 발행

## 2. 사용자 조회

진입점: `GET /api/v1/festivals`, `GET /api/v1/festivals/{groupId}/performances`

```
GET /api/v1/festivals                                             [인증 불필요]
        │
        ▼
FestivalGroupService.getCards()
        │
        ▼
FestivalCardCacheService.get(오늘)         [Caffeine, 키=오늘 날짜, 10분 만료, 최대 2일치]
  캐시 미스 → FestivalGroupPort.findVisibleGroups(오늘)
    WHERE hidden=false, performanceCount>0, endDate >= 오늘   ORDER BY startDate, id
        │
        ├─ performanceCount >= 2 → 카드(label=FestivalName.label, 회차 있으면 "제N회 축제명")
        └─ performanceCount == 1 → singlePerformanceId로 공연 한 건 노출


GET /api/v1/festivals/{groupId}/performances?cursorStartAt&cursorId&size   [인증 불필요]
        │
        ▼
FestivalGroupService.getPerformances(groupId, ...)                [readOnly]
  group.isHidden() → 404
        │
        ▼
FestivalGroupQueryRepository.findGroupPerformances(groupId, 오늘, cursorStartAt, cursorId, size)
  WHERE festival_group_id=groupId, deleted=false,
        end_date IS NULL OR end_date >= 오늘,
        (start_date, id) 커서              ORDER BY start_date, id
```

| 결정 | 내용 |
|---|---|
| 캐시 무효화 | 재계산·숨기기·합치기·소속변경 커밋 뒤 outbox(`FESTIVAL_CARD_CACHE_EVICT`)로 `invalidateAll()` — 안 닿는 인스턴스도 10분 뒤 만료 |
| 공연중→공연예정 정렬 | 공연중은 시작일<=오늘, 공연예정은 시작일>=내일이라 `start_date` 오름차순이 곧 공연중→공연예정 순 |
| 합치기로 비워진 옛 카드 id 조회 | `performanceCount=0`이라도 행은 남아 404 대신 빈 목록 반환(대상 카드로 따라가지 않음) |

**관련 컴포넌트**
- `FestivalCardCacheService` — 날짜 키 L1 캐시, 커밋 뒤 outbox로 무효화
- `FestivalGroupQueryRepository.findVisibleGroups`/`findGroupPerformances` — 목록·카드 내 공연 쿼리

## 3. 관리자 — 숨기기 / 합치기 / 소속 변경

진입점: `PATCH /api/v1/admin/festivals/{groupId}/hidden`, `POST .../{groupId}/merge`, `POST .../performances/{performanceId}/move` (모두 MASTER 권한)

```
PATCH /admin/festivals/{groupId}/hidden   {hidden}
        │
        ▼
FestivalGroupService.updateHidden(groupId, hidden)   [@Transactional]
  group.updateHidden(hidden) → evictCardCache()
```

```
POST /admin/festivals/{groupId}/merge   {targetGroupId}
        │
        ▼
FestivalGroupService.merge(sourceId, targetId)        [@Transactional]
  source.assertMergeableInto(target)                   같은 카드 → 400
        │
        ▼  source 소속 공연마다 target.retitle(title) 계산 → 바뀐 것만 모음
        │
        ▼
FestivalGroupQueryRepository.moveGroupPerformances(sourceId, targetId, retitled)
  UPDATE performance SET title=?  WHERE id=? AND festival_group_id=sourceId      (바뀐 공연만)
  UPDATE performance SET festival_group_id=targetId, festival_group_pinned=TRUE
         WHERE festival_group_id=sourceId                                        (source 묶음 전체)
        │
        ▼  source·target 카드 값 재계산(refreshSnapshot) → evictCardCache()
        │
        ▼  공연명이 바뀐 공연마다
outbox(PERFORMANCE_DETAIL_CACHE_EVICT, performanceId)
```

```
POST /admin/festivals/performances/{performanceId}/move   {targetGroupId}
        │
        ▼
FestivalGroupService.movePerformance(performanceId, targetGroupId)   [@Transactional]
  findFestivalPerformance 없음/축제 공연 아님 → 404
  row.assertMovableTo(targetGroupId)                                  이미 그 카드 소속 → 400
        │
        ▼
title = target.retitle(row.title())
        │
        ▼
FestivalGroupQueryRepository.movePerformance(id, expectedGroupId=row.festivalGroupId(), targetGroupId, title)
  UPDATE ... WHERE id=? AND festival_group_id IS NOT DISTINCT FROM expectedGroupId
  0행(다른 요청이 먼저 바꿈) → 409
        │
        ▼  옮기기 전·후 카드 값 재계산(refreshSnapshots) → evictCardCache()
        │
        ▼
outbox(PERFORMANCE_DETAIL_CACHE_EVICT, performanceId)
```

| 결정 | 내용 |
|---|---|
| `retitle` 적용 조건 | 카드 이름(`name`)으로 다시 뽑은 축제명의 묶음 키가 그 카드의 `groupKey`와 같을 때만 공연명 교체. 다르면(혼자 묶인 `P:` 카드, 공연 없는 카드 등) 공연명 그대로 둠 |
| 공연명 길이 초과 | 바뀐 공연명이 255자(`performance.title` 컬럼 길이) 넘으면 `FestivalGroup.retitle`에서 400 |
| merge vs move | merge는 source 묶음 전체를 옮기고(카드끼리 합치지 않음), move는 공연 한 건만 옮김 — 둘 다 옮긴 공연은 `festival_group_pinned=true`로 확정 |
| 되돌리기 | 전용 엔드포인트 없음 — 원래 카드로 다시 move |

**관련 컴포넌트**
- `FestivalGroup.retitle`/`assertMergeableInto`/`label` — 합치기·이동 검증, 공연명 교체, 카드 표시 이름
- `FestivalGroupQueryRepository.moveGroupPerformances`/`movePerformance` — 소속 이동 JDBC 갱신
- `FestivalGroupService.refreshSnapshot(s)` — 소속이 바뀐 카드들의 값 재계산

## 데이터 모델

### `festival_group`

| 컬럼 | 설명 |
|---|---|
| `id` | PK |
| `group_key` | unique. 공백 제거·소문자 축제명_연도, 또는 `P:공연id` |
| `name`, `round_no` | `FestivalGroupSnapshot`이 매일/변경 시 재계산 |
| `festival_year` | 생성 시 시작 연도로 고정(이후 안 바뀜) |
| `start_date`, `end_date` | 묶음 내 최소 시작일 ~ (종료일 없으면 시작일) 최댓값 |
| `poster_url`, `representative_performance_id` | 종료일(`endOrStart`)이 가장 늦은 공연 |
| `performance_count` | 0이면 사용자 목록에서 빠짐(행은 남음) |
| `hidden` | 관리자 숨김. 재계산이 건드리지 않음 |

### `performance` (연극제 관련 컬럼만)

| 컬럼 | 설명 |
|---|---|
| `festival_group_id` | 소속 묶음. FK 없음 |
| `festival_group_pinned` | `true`면 재계산이 키로 다시 묶지 않음(merge·move가 설정, 그 전엔 `false`) |

## 관련 파일

| 파일 | 역할 |
|---|---|
| `performance/festival/domain/FestivalGroup.java` | 카드 엔티티 — 숨김, 합치기 가드, 공연명 교체(`retitle`) |
| `performance/festival/domain/FestivalGroupKey.java` | 축제명·연도 → 묶음 키 |
| `performance/festival/domain/FestivalName.java` | 공연명 ↔ 축제명·회차 추출/치환, 카드 표시 이름 |
| `performance/festival/domain/FestivalGroupSnapshot.java` | 묶음 공연들로 카드 값 계산 |
| `performance/festival/dto/FestivalPerformanceRow.java` | 재계산·소속 변경용 축제 공연 한 건 projection |
| `performance/festival/dto/Festival*Response.java`, `FestivalHiddenRequest.java`, `FestivalMergeRequest.java`, `FestivalPerformanceMoveRequest.java` | 요청·응답 DTO |
| `performance/festival/port/FestivalGroupPort.java`, `adapter/FestivalGroupPersistenceAdapter.java` | out port·구현 |
| `performance/festival/repository/FestivalGroupRepository.java` | JPA — id/groupKey 조회, saveAll |
| `performance/festival/repository/FestivalGroupQueryRepository.java` | QueryDSL/JDBC — 대상 조회, 목록, 소속 이동 갱신(§1~§3) |
| `performance/festival/service/FestivalGroupingService.java` | 매일 묶음 재계산(§1) |
| `performance/festival/service/FestivalGroupService.java` | 사용자 조회, 관리자 숨기기·합치기·소속 변경(§2·§3) |
| `performance/festival/service/FestivalCardCacheService.java` | 탭 목록 L1 캐시(§2) |
| `performance/festival/controller/FestivalController.java` | `GET /festivals`, `GET /festivals/{groupId}/performances`(§2) |
| `admin/FestivalAdminController.java` | `GET`/`PATCH`/`POST /admin/festivals/...`(§3) |
| `config/web/ApiVersionPathConfig.java` | 전체 컨트롤러에 `/api/v1` prefix 부여 |
| `performance/batch/BatchConfig.java` (`festivalGroupStep`) | `kopisFetchJob` 마지막 단계에서 재계산 호출 |
| `event/event/FestivalCardCacheEvictEvent.java` | 캐시 무효화 outbox 이벤트 payload |
| `db/changelog/changes/113-add-festival-group.sql` | `festival_group` 테이블, `performance.festival_group_id` |
| `db/changelog/changes/114-activate-festival-genre-keyword.sql` | GENRE 검색어에 `FESTIVAL` 추가 |
| `db/changelog/changes/115-festival-performance-pinned-group.sql` | `festival_group_pinned` 추가, 카드 합치기 컬럼(`merged_into_group_id`) 삭제 |
| `db/changelog/changes/116-drop-performance-previous-festival-group.sql` | 되돌리기용 `previous_festival_group_id` 삭제 |

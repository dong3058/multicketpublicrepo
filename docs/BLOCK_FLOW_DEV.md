# 공연 차단(Block) 플로우

> 파일 위치: `docs/BLOCK_FLOW_DEV.md`
> 관련 코드: `com.yeogong.demo.block.*`
> 설계 이유(별도 테이블인 이유, 신고와 분리한 이유, NOT EXISTS 서브쿼리인 이유)는 문서가 아니라
> `Block`/`BlockService`/`BlockRepositoryAdvance.notBlockedByMember`의 클래스·메서드 주석 참고.

## 개요

| 항목 | 값 |
|---|---|
| 테이블 | `block` |
| 유니크 제약 | `(member_id, performance_id)` |
| 삭제 방식 | soft delete(`deleted`), 재차단 시 `restore()`로 복원(행 재사용) |
| 차단 대상 | `performance.isKopisLinked() == false`(창작자 직접 등록 공연)인 경우만 — KOPIS 연동 공연은 `IllegalArgumentException`(400) |
| 목록 페이지 크기 | `BlockRepositoryAdvance.PAGE_SIZE = 10`, 커서는 `blockId` 내림차순 |
| 신고(Report)와의 관계 | 완전히 독립 — 신고해도 자동 차단되지 않고, 차단도 신고 여부와 무관 |

## 1. 차단/해제/내 차단 목록

```
POST /api/v1/blocks/{performanceId}
        │
        ▼
BlockService.block(performanceId)   [@Transactional]
        │
        ▼
Block.validateTarget(performance)
  └─ performance.isKopisLinked() == true → IllegalArgumentException(400)
        │  false
        ▼
blockPort.findByMemberIdAndPerformanceId(memberId, performanceId)
  ├─ 있음 → Block.restore()
  └─ 없음 → blockPort.save(new Block(member, performance))


DELETE /api/v1/blocks/{performanceId}              GET /api/v1/blocks?cursorId=
        │                                                   │
        ▼                                                   ▼
BlockService.unblock(performanceId)                BlockService.getMyBlocks(cursorId)
  [@Transactional]                                    [@Transactional(readOnly = true)]
        │                                                   │
        ▼                                                   ▼
blockPort.findByMemberIdAndPerformanceId             blockPort.findMyBlocks(memberId, cursorId)
  있으면 → Block.softDelete()                          → BlockRepositoryAdvance.getMyBlocks
                                                          WHERE member_id=? AND deleted=false
                                                            AND performance.deleted=false
                                                            AND notHiddenKopis(performance)
                                                          ORDER BY block.id DESC LIMIT 11
                                                          → BlockCursorResponse(items≤10, hasNext)
```

**관련 컴포넌트**
- `Block.validateTarget` — 신규 생성·soft-delete 복원 양쪽에서 같은 규칙으로 차단 대상 검증
- `BlockService` — block/unblock/getMyBlocks 3개 메서드, `BlockController` 전용
- `BlockPort`/`BlockPersistenceAdapter` — out port와 JPA/QueryDSL 구현(서비스는 port만 의존)
- `BlockRepositoryAdvance.getMyBlocks` — 커서 조회. `CollectedGenrePolicy.notHiddenKopis`는 차단 대상이 이미 비 KOPIS 공연이라 상시 참(안전망)

---

## 2. 공연 목록/추천/임박 조회에서 차단된 공연 제외

```
AdvancePerformanceRepository
  ├─ getPerformances            (GET /api/v1/performances — buildFilter에서 조립)
  ├─ getRecommendPerformance    (GET /api/v1/performances/recommend — 로그인 회원)
  └─ getImminentPerformances    (GET /api/v1/performances/imminent)
        │
        ▼
blockRepositoryAdvance.notBlockedByMember(memberId)
  └─ memberId == null(비로그인) → null 반환 → BooleanBuilder.and(null)이 무시돼 조건 자체가 빠짐
        │  memberId 있음
        ▼
NOT EXISTS (SELECT 1 FROM block
            WHERE block.member_id = :memberId
              AND block.performance = performance
              AND block.deleted = false)
  → 메인 쿼리 WHERE 절에 그대로 AND
```

| 차단 필터가 걸리지 않는 조회 | 메서드/엔드포인트 |
|---|---|
| 비로그인 기본 추천 | `getDefaultRecommendPerformance` |
| 공연 상세 | `GET /api/v1/performances/{id}`(v2 포함) |
| 자동완성 | `findAllForAutoComplete` |
| 즐겨찾기 목록 | `FavoriteService` 경로 |
| 공유 카드 | `GET /p/{id}`(`ShareController`) |

**관련 컴포넌트**
- `BlockRepositoryAdvance.notBlockedByMember` — 상관 서브쿼리 하나로 메인 쿼리 결과 행 수에 영향 없이 필터링

---

## 3. 회원 탈퇴 · 공연 삭제 시 차단 레코드 정리

```
[회원 본인 탈퇴 — 신청 트랜잭션]
MemberService.delete()   [@Transactional]
        │
        ▼
memberWithdrawalCleanupService.deletePersonalData(memberId)
        │
        ▼
blockPort.deleteAllByMemberId(memberId)
  → 그 회원이 건 차단을 soft-delete 여부 무관하게 행째 DELETE (member FK라 member row 삭제 전 필수)


[공연 직접 삭제]                              [창작자 탈퇴 후처리 — MQ]
PerformanceUpdateService                    RabbitMqManager.processMemberEvent(MEMBER_DELETE)
  .deletePerformance(performanceId)                 │
  [@Transactional]                                  ▼
        │                                    PerformanceUpdateService
        ▼                                      .closePerformancesByMember(memberId)
softDeleteDependents(performanceId)                  │  (등록 공연마다 self 호출, fail-fast)
  └─ blockPort.softDeleteAllByPerformanceId(id)      ▼
                                             .closeForWithdrawal(performanceId)   [@Transactional]
                                               └─ blockPort.softDeleteAllByPerformanceId(id)
```

| 경로 | 대상 | 방식 |
|---|---|---|
| 회원 본인 탈퇴 | 그 회원이 건 모든 차단 | hard delete(`deleteAllByMemberId`) |
| 공연 삭제(창작자 직접/탈퇴 후처리) | 그 공연에 걸린 모든 차단 | soft delete(`softDeleteAllByPerformanceId`) — 다른 회원의 차단 행 자체는 남지만 `deleted=true`라 §1·§2 조회에서 빠짐 |

**관련 컴포넌트**
- `MemberWithdrawalCleanupService.deletePersonalData` — 탈퇴 신청 트랜잭션 안에서 바로 지워도 되는 개인 데이터 일괄 삭제(`block` 포함)
- `PerformanceUpdateService.closeForWithdrawal`/`deletePerformance` — 공연이 사라질 때 그 공연에 걸린 차단을 soft-delete

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `domain/.../block/Block.java` | 엔티티, `validateTarget`/`restore`/`softDelete` |
| `domain/.../block/port/BlockPort.java` | out port |
| `domain/.../block/adapter/BlockPersistenceAdapter.java` | port 구현(JPA+QueryDSL 저장소를 감쌈) |
| `domain/.../block/repository/BlockRepository.java` | Spring Data — 단건 조회/저장 |
| `domain/.../block/repository/BlockRepositoryAdvance.java` | 커서 목록(`getMyBlocks`)·상관 서브쿼리(`notBlockedByMember`)·삭제 정리(`deleteAllByMemberId`/`softDeleteAllByPerformanceId`) |
| `domain/.../block/service/BlockService.java` | `block`/`unblock`/`getMyBlocks` |
| `domain/.../block/dto/BlockItemDto.java`, `BlockCursorResponse.java` | 응답 DTO |
| `app/.../block/controller/BlockController.java` | `POST`/`DELETE /blocks/{performanceId}`, `GET /blocks`(전역 `/api/v1` prefix는 `ApiVersionPathConfig`) |
| `domain/.../performance/Performance.java` | `isKopisLinked()` — 차단 대상 판정 기준 |
| `domain/.../performance/repository/AdvancePerformanceRepository.java` | 목록/추천/임박 조회에 `notBlockedByMember` 연동 |
| `domain/.../performance/service/PerformanceUpdateService.java` | `deletePerformance`/`closeForWithdrawal`/`closePerformancesByMember` — 공연 삭제·창작자 탈퇴 시 차단 soft-delete |
| `domain/.../member/service/MemberService.java` | `delete()` — 회원 탈퇴 신청 진입점 |
| `domain/.../member/service/MemberWithdrawalCleanupService.java` | `deletePersonalData` — 회원 탈퇴 시 차단 hard-delete |
| `infra/.../config/mq/RabbitMqManager.java` | `processMemberEvent` — `MEMBER_DELETE` 소비, 창작자 탈퇴 후처리 진입점 |
| `domain/src/main/resources/db/changelog/changes/048-add-block-table.sql` | `block` 테이블 생성 |

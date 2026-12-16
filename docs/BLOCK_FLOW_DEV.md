# 공연 차단(Block) 플로우

> 파일 위치: `docs/BLOCK_FLOW_DEV.md`
> 설계 배경(왜 별도 테이블인지, 왜 신고와 분리했는지, NOT EXISTS 서브쿼리인 이유 등)은 문서가 아니라
> `Block`/`BlockService`/`BlockRepositoryAdvance.notBlockedByMember`의 클래스·메서드 주석 참고.

## 1. 차단/해제/내 차단 목록

```
POST /api/v1/blocks/{performanceId}
        │
        ▼
BlockService.block(performanceId)
        │
        ▼
performance.getKopisId() != null?
  └─ Yes → IllegalArgumentException(400) — 창작자 등록 공연만 차단 대상
        │  No
        ▼
기존 Block 있음? → restore() : 새로 save()


DELETE /api/v1/blocks/{performanceId}          GET /api/v1/blocks?cursorId=
        │                                            │
        ▼                                            ▼
BlockService.unblock(performanceId)          BlockService.getMyBlocks(cursorId)
        │                                            │
        ▼                                            ▼
Block.softDelete()                           BlockRepositoryAdvance.getMyBlocks(memberId, cursorId)
```

**관련 컴포넌트**
- `Block` — 회원×공연 유니크 차단 엔티티(soft delete)
- `BlockService` — 차단/해제/내 목록 3개 메서드, `BlockController` 전용
- `BlockRepositoryAdvance` — 내 차단 커서 조회 + `notBlockedByMember` 상관 서브쿼리 + 회원/공연 삭제 시 정리

---

## 2. 공연 목록/추천/임박 조회에서 차단된 공연 제외

```
AdvancePerformanceRepository
  ├─ buildFilter              (GET /api/v1/performances — 국내 검색 목록)
  ├─ getRecommendPerformance  (GET /api/v1/performances/recommend — 로그인 회원)
  └─ getImminentPerformances  (GET /api/v1/performances/imminent)
        │
        ▼
blockRepositoryAdvance.notBlockedByMember(memberId)   ← NOT EXISTS 상관 서브쿼리
        │
        ▼
쿼리 WHERE 절에 추가 (memberId null이면 조건 자체가 무시됨)
```

- 차단 필터가 걸리지 않는 조회: 비로그인 기본 추천(`getDefaultRecommendPerformance`), 공연 상세
  (`GET /api/v1/performances/{id}`, v2 포함), 자동완성, 즐겨찾기 목록, 공유 카드(`GET /p/{id}`).

**관련 컴포넌트**
- `BlockRepositoryAdvance.notBlockedByMember` — 차단 여부를 메인 쿼리 결과 행 수에 영향 없이 필터링

---

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `block/Block.java` | 엔티티 |
| `block/BlockRepository.java` | 단건 조회 |
| `block/BlockRepositoryAdvance.java` | 커서 목록/상관 서브쿼리/삭제 시 정리 |
| `block/BlockService.java` | block/unblock/getMyBlocks |
| `block/BlockController.java` | `POST`/`DELETE /api/v1/blocks/{performanceId}`, `GET /api/v1/blocks` |
| `performance/repository/AdvancePerformanceRepository.java` | 목록/추천 조회에 차단 필터 연동 |
| `performance/service/PerformanceUpdateService.java`, `member/service/MemberService.java` | 공연/회원 삭제 시 차단 레코드 정리 |
| `db/changelog/changes/048-add-block-table.sql` | `block` 테이블 생성 |

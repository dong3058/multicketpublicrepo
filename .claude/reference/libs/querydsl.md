# QueryDSL 5 (jakarta)

## 위치
- 쿼리 클래스: `domain/.../<도메인>/repository/*RepositoryAdvance`, `*RepositoryImpl` — `JPAQueryFactory` 주입.
- Q 클래스는 `domain/src/main/generated`에 생성. 안 보이면 빌드 먼저.

## 이렇게 쓴다
- 목록·통계는 `Projections`로 DTO를 바로 만든다. 엔티티를 가져와 서비스에서 변환하지 않는다.
- 동적 조건은 `BooleanExpression` 반환 메서드로 쪼개고 null이면 조건 없음.
- 페이지네이션은 커서 방식(`cursorId`, `cursorStartDate` + `limit(size + 1)`)이 기본. offset 페이지네이션을 새로 만들지 않는다.
- 집계는 `CaseBuilder`로 상태별 합계를 한 쿼리에서 낸다(`OrderAdvanceRepositoryImpl.getSessionSeatStatistics`).
- 연관 엔티티가 필요한 조회만 `fetchJoin()`. 컬렉션 fetch join에 페이징을 같이 걸지 않는다.
- 조건부 일괄 변경은 `queryFactory.update(...)` 가능(`BlockRepositoryAdvance`, `FavoriteRepositoryAdvance`).
- 다른 저장소의 QueryDSL 조건 재사용은 저장소끼리 직접 호출해도 된다(영속 계층 내부 조합).

## 테스트
- 실제 Postgres 문법 검증이 필요하므로 `@DataJpaTest` + `replace = NONE`(`spring-test.md`).

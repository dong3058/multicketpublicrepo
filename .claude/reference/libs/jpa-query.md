# Spring Data JPA — 조회·저장소 구성

## 설정 (application-dev.yaml)
- `open-in-view: false` — 트랜잭션 밖 지연 로딩은 `LazyInitializationException`. 응답에 필요한 연관은 서비스 트랜잭션 안에서 로딩한다.
- `default_batch_fetch_size: 100` — 지연 로딩 컬렉션·프록시는 100개 단위 `IN` 조회로 묶인다. 그래도 반복문 안의 저장소 호출은 N+1이다.
- 키 생성은 전부 `GenerationType.IDENTITY`, `hibernate.jdbc.batch_size` 미설정 → `saveAll`은 한 건씩 insert.

## 저장소 구성
- Spring Data 인터페이스(`XxxRepository`) + QueryDSL(`XxxRepositoryAdvance`/`*RepositoryImpl`) + JDBC(`XxxJdbcRepository`)를 도메인별로 둔다.
- 서비스는 이것들을 직접 주입하지 않고 `<도메인>/port/XxxPort`만 주입한다. `<도메인>/adapter/XxxPersistenceAdapter`(`@Component`)가 얇게 위임한다.
- 한 도메인의 저장소 여럿은 포트 하나로 묶고, 이름·시그니처가 충돌하면 집계 단위로 포트를 나눈다(`TicketDatePort`/`TicketInfoPort`/`DiscountPort`).
- 포트에는 서비스가 실제로 쓰는 메서드만 올린다.

## 조회 패턴
- 단건 + 연관: `@Query("... JOIN FETCH ...")`(예: `OrderRepository.findByIdWithMember`). `@EntityGraph`는 쓰지 않는다.
- 일부 컬럼만: `@Query("SELECT m.id ...")`로 명시. 파생 쿼리 `findIdBy...`는 엔티티 전체를 가져와 타입 에러가 난다.
- 목록·통계 화면: QueryDSL DTO 프로젝션(`querydsl.md`).

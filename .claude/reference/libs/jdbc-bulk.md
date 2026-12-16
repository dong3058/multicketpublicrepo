# JdbcTemplate — 대량 저장·핫패스

## 쓰는 곳
- 벌크 insert/update: `PerformanceJdbcRepository`, `OverseaPerformanceJdbcRepository`, `OverseaPerformanceGroupJdbcRepository`, 정산 생성(`SettlementJdbcRepository`), 사용자 로그 적재.
- 핫패스 upsert: `InboxEventRepository`(`ON CONFLICT (event_id) DO UPDATE ... RETURNING`) — `@Modifying` native는 `RETURNING`을 못 받아서 JDBC로 쓴다.

## 이렇게 쓴다
- `jdbcTemplate.batchUpdate(SQL, items, items.size(), (ps, item) -> ...)` 형태로 한 번에 보낸다.
- 클래스 이름은 `*JdbcRepository`, `domain`의 저장소 패키지에 두고 포트로 노출한다.
- JPA 엔티티 기본값(`@ColumnDefault`, `@Version` 0 등)은 JDBC insert에 자동 적용되지 않으니 SQL이나 DB 기본값으로 채운다.
- 벌크 적재와 완료 표시가 짝이면 같은 DataSource에서 한 트랜잭션으로 묶는다(`USER_LOG` 적재 + `markDone`).
- 중복 실행 가능성이 있으면 `ON CONFLICT DO NOTHING/UPDATE`로 멱등하게 만든다.

## 하지 않는 것
- 수백 건 이상을 `saveAll`로 저장하지 않는다(IDENTITY라 건별 insert).
- 벌크 SQL 뒤 같은 트랜잭션에서 JPA 엔티티를 그대로 믿지 않는다(영속성 컨텍스트와 불일치).

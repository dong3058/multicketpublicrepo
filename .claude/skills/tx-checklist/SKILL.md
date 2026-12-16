---
name: tx-checklist
description: 트랜잭션·동시성·정합성 검사 기준 — 원자적 쿼리, 트랜잭션 안 외부 호출, N+1, 대량 저장, 락 범위. 서비스·저장소 변경 리뷰 시 사용.
---
## 검사 항목
- [BLOCKER] 동시성·정합성이 필요한 갱신은 원자적 쿼리로 처리한다
  - 통과: "조회 후 엔티티 값 수정" 대신 조건부 UPDATE(`WHERE amountLeft >= :qty`, `WHERE status = :from`)나 `ON CONFLICT` upsert를 쓰고, 영향 행 수 0을 실패로 처리
- [BLOCKER] 트랜잭션과 함께 롤백되지 않는 외부 API 호출이 트랜잭션 안에 없다
  - 통과: `@Transactional` 호출 체인 안에 PortOne·이니시스·메일·FCM·Slack·R2 호출 없음. 응답에 결과가 필요 없는 호출은 `OutboxEventPublisher`로 적재. 결과가 응답에 필요한 호출(결제 승인·취소, 본인인증 조회)만 트랜잭션 밖에서 직접 호출
- [BLOCKER] 데이터 조회에 N+1이 없다
  - 통과: 반복문 안에서 지연 로딩·저장소 호출 없음. 연관은 fetch join이나 `IN` 일괄 조회, 목록 화면은 DTO 프로젝션
- [BLOCKER] 대량 저장은 bulk insert로 처리한다
  - 통과: 수백 건 이상 insert/update는 `*JdbcRepository`의 `JdbcTemplate.batchUpdate`. 대량 `saveAll` 없음(IDENTITY 키라 배치 안 됨)
- [BLOCKER] 락 범위가 트랜잭션 커밋보다 넓다
  - 통과: 락 획득 → 트랜잭션 시작 → 커밋 → 락 해제 순서. 락을 잡는 호출부에는 트랜잭션이 없음
- [WARN] `@Transactional`이 private 메서드나 같은 클래스 내부 호출에 걸려 있지 않다
  - 통과: public 메서드이고 다른 빈에서 호출됨
- [WARN] `@Modifying` 벌크 쿼리 뒤 같은 트랜잭션에서 엔티티를 다시 읽으면 영속성 컨텍스트를 맞춘다
  - 통과: `flushAutomatically`/`clearAutomatically` 지정 또는 재조회

## 참고 (해당 코드가 있을 때만 읽을 것)
- 조건부 UPDATE·`@Version`·`@Modifying` → `.claude/reference/libs/jpa-locking.md`
- Redisson·JVM 락 → `.claude/reference/libs/redisson.md`
- 조회·fetch 전략 → `.claude/reference/libs/jpa-query.md`
- 대량 저장 → `.claude/reference/libs/jdbc-bulk.md`
- 외부 호출을 트랜잭션 밖으로 빼기 → `.claude/reference/libs/rabbitmq-outbox.md`

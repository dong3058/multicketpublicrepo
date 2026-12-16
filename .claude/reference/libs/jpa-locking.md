# Spring Data JPA — 락·원자적 갱신

## 이 프로젝트의 방식
- 비관적 락(`@Lock`, `PESSIMISTIC_*`, `FOR UPDATE`)은 쓰지 않는다. 동시성 방어는 **조건부 UPDATE + 영향 행 수 확인**이 기본이다.
  - 재고: `TicketDateRepository.decreaseAmountLeft` — `WHERE td.id = :id AND td.amountLeft >= :qty`, 0이면 재고 부족
  - 주문 상태: `OrderRepository.updateStatusIfCurrent` — `WHERE status = :from`, 다중 인스턴스에서의 최종 방어선
  - 복원: `restoreAmountLeft`류는 `Performance.ticketAmount`를 넘지 않게 조건을 건다
- 낙관적 락 `@Version`은 `Settlement` 한 곳만. JDBC 벌크 생성과 함께 쓰므로 컬럼에 DB 기본값 0(`@ColumnDefault("0")`)을 둔다.
- 엔티티 메서드(`TicketDate.deductAmountLeft`)는 이미 잠긴/검증된 엔티티 상태 변경용이다. 동시 요청 경로의 재고 차감에는 쓰지 않는다.

## `@Modifying` 규칙
- 반환 타입은 `int`(영향 행 수)로 받고 호출부에서 0을 처리한다.
- 같은 트랜잭션에서 대상 엔티티를 이미 읽었거나 다시 읽으면 `flushAutomatically = true`·`clearAutomatically = true`를 붙인다.
- 저장소에 쿼리 추가 → `<도메인>/port` 선언 → adapter 위임 → 서비스는 포트로 호출.

## 하지 않는 것
- 조회한 엔티티 값을 비교한 뒤 setter로 바꾸는 "확인 후 갱신"을 동시 요청 경로에 쓰지 않는다.
- 새 `@Version`을 추가하면서 `OptimisticLockException` 재시도 정책 없이 두지 않는다.

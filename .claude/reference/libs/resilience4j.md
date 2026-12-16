# Resilience4j — 서킷 브레이커

## 쓰는 곳
- 브레이커 하나: `PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER`("portOne") — PortOne 결제 호출과 정산 지급요청이 같이 쓴다.
- 적용: `PaymentClientService`·`PlatformTransferClientService` 메서드의 `@CircuitBreaker(name = PORTONE_CIRCUIT_BREAKER)`.
- 사전 차단: 실시간 경로(예매·결제 확인·취소·웹훅)는 호출부 **맨 위**에서 `PortOneAvailabilityGuard`(포트 `PaymentGatewayAvailability`)로 OPEN이면 바로 거절 — CLOSED·HALF_OPEN 허용. 배치(`PendingOrderScheduler`)·`PendingOrderQueueConsumer`는 CLOSED만 허용.

## 설정 값
- 시간 기반 창 20초, 실패율 50% 이상이면 열림, 열린 뒤 30초 후 자동 반열림, 반열림 시 10건 시험.
- `recordExceptions(PgProviderFailureException.class)`만 실패로 센다 — 카드 한도·잔액 부족 같은 사용자 원인 실패는 브레이커를 열지 않는다.

## 이렇게 쓴다
- 새 PG 호출은 `infra`의 클라이언트 서비스 메서드에 같은 브레이커 이름으로 붙인다. 새 브레이커를 만들려면 이유를 설정 주석에 남긴다.
- PG 장애성 예외만 `PgProviderFailureException`으로 감싸 던진다.
- AOP 순서: `@CircuitBreaker`(LOWEST - 3)는 락보다 안쪽, 트랜잭션보다 바깥(`AopOrder` 주석).
- 재시도(`@Retry`)는 쓰지 않는다 — 결제·이체는 중복 실행 위험이 있다.

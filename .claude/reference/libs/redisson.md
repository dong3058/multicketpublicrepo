# Redisson — 분산 락·지연 큐 (그리고 JVM 락)

## 실제로 쓰는 곳
- PENDING 주문 만료 지연 큐: `PendingOrderQueue` 포트 → `PendingOrderQueueProducer`(`RDelayedQueue`) / `PendingOrderQueueConsumer`(`RBlockingQueue.take()` 장기 워커, `ThreadConfig`의 전용 스레드).
- 요청 수 제한 버킷 저장소(`bucket4j.md`).
- 분산 락 입구 두 개는 준비만 돼 있고 운영 경로 호출처는 없다(아래).

## 분산 락 입구 (새로 락이 필요하면 이것만 쓴다)
- `@DistributedLock(key = "#spel", prefix, waitTime, leaseTime)` — `DistributedLockAop`, `AopOrder.DISTRIBUTED_LOCK`(트랜잭션 바깥, 커밋 후 해제).
  - `waitTime = -1`(기본): `lock()` 무한 대기 + watchdog 연장. 0 이상이면 `tryLock`, 실패 시 예외.
  - `key`가 비면 `Idempotency-Key` 헤더를 키로 쓴다(레거시).
- `DistributedLockExecutor`(domain 포트, 구현 `RedissonLockExecutor`) — 못 잡았을 때 처리를 호출부가 정할 때. `runWithLock` 대기 실행, `tryRunWithLock` 즉시 시도.
- domain에서 `RedissonClient`를 직접 쓰지 않는다. 해제는 `finally` + `isHeldByCurrentThread()`. 작업 길이를 모르면 leaseTime -1(watchdog).

## 현재 동시성 방어는 JVM 락 (단일 인스턴스 전제)
- `MemberPurchaseLock`(회원 단위 예매, 7초 대기), `OrderStatusLock`(주문 상태 변경, 키는 항상 orderId, 30초 대기).
- 인스턴스를 2대 이상으로 늘리기 전에 위 분산 락 입구로 바꿔야 한다(TODO.md). 그 전까지 최종 방어선은 조건부 UPDATE(`jpa-locking.md`).
- 새 JVM 락은 `ReentrantLock`(가상 스레드 pinning 방지) + 참조 카운트로 키 정리. 시간·크기 만료 캐시에 락 객체를 두지 않는다.

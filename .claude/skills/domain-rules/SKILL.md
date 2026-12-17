---
name: domain-rules
description: 도메인 규칙 검사 기준 — 상태 전이 통로, Outbox 발행, 권한 애스펙트·AOP 순서, 배치 재시작 가드(API 계약 버전은 api-versioning). 상태·이벤트·엔드포인트·배치를 건드리는 변경 리뷰 시 사용.
---
## 검사 항목
- [BLOCKER] 회원·문의·주문 상태는 `*StatusTransitionService`로만 바꾼다
  - 통과: `MemberStatus`/`InquiryStatus` 직접 대입 없음. `Order`는 `assertTransition()` 통과 후 도메인 메서드(`confirmSuccess`/`failPayment`/`cancelOrder`)로 변경. 가입·주문 생성 초기 상태만 예외
- [BLOCKER] 커밋 후 처리는 Outbox로만 발행한다
  - 통과: 새 `@TransactionalEventListener`·`ApplicationEventPublisher`·`RabbitTemplate` 직접 발행 없음. 새 이벤트는 `OutboxEventType` 추가 + 소비측 분기 + 큐 매핑까지 있음
- [BLOCKER] 창작자 공연·티켓 변경 엔드포인트에 소유권 검사가 있다
  - 통과: `@IsWriter` 적용 또는 서비스에서 소유자 비교
- [BLOCKER] 새 애스펙트는 `AopOrder` 상수로 `@Order`를 단다
  - 통과: `HIGHEST_PRECEDENCE` 직접 사용 없음, 락 애스펙트는 트랜잭션 바깥
- [BLOCKER] 정산 지급요청은 관리자 수동 트리거만 있다
  - 통과: 정산 생성 경로에서 `SETTLEMENT_TRANSFER` 자동 발행 없음, PortOne 수기 이체 호출 없음
- [WARN] 배치 `beforeJob()`에서 현재 시각을 계산하면 재시작 가드가 있다
  - 통과: ExecutionContext에 값이 있으면 재계산하지 않음
- [WARN] 이상해 보이는 코드(주석 처리된 `@Scheduled`, 빠진 검증)를 고치기 전에 주변 주석·커밋 이력으로 의도적 보류인지 확인했다

## 참고 (해당 코드가 있을 때만 읽을 것)
- 상태 머신 설정·전이 서비스 → `.claude/reference/libs/statemachine.md`
- Outbox 이벤트 추가·소비 → `.claude/reference/libs/rabbitmq-outbox.md`
- 배치 잡 → `.claude/reference/libs/spring-batch.md`
- 요청 수 제한 → `.claude/reference/libs/bucket4j.md`
- 결제·이니시스·서킷 브레이커 → `.claude/reference/libs/portone.md`, `.claude/reference/libs/resilience4j.md`
- 엔티티 컬럼·테이블 변경 → `.claude/reference/libs/liquibase.md`
- 로컬 캐시 무효화 → `.claude/reference/libs/caffeine.md`

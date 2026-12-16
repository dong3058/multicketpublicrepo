# spring-statemachine-core 3.2

## 구조
- 설정: `domain/.../config/statemachine/{Member,Order,Inquiry}StateMachineConfig` — `StateMachineFactory<상태, *Event>`로 허용 전이만 선언.
- 통로: `MemberStatusTransitionService`, `InquiryStatusTransitionService`, `OrderStatusTransitionService`.

## 이렇게 쓴다
- 호출마다 `getStateMachine(UUID)` → `resetStateMachineReactively(현재 상태)` → `startReactively().block()` → `sendEventCollect(Mono.just(msg)).block()` → `stopReactively().block()`.
- 결과에 `ACCEPTED`가 없으면 전용 예외(400)를 던진다.
- Reactor 타입은 서비스 밖으로 내보내지 않는다. 호출부는 평범한 블로킹 메서드만 본다.
- Member·Inquiry: 전이 서비스가 엔티티 상태까지 바꾼다(`member.updateMemberStatus`).
- Order: `assertTransition()`은 검증만. 실제 변경·부수효과(재고 복원, 환불액)는 `Order.confirmSuccess/failPayment/cancelOrder`.
- 부수효과를 statemachine `Action`에 넣지 않는다 — 예외가 자동 전파되지 않는다.
- 가입·주문 생성 시점의 초기 상태 결정은 FSM 밖이다.

## 전이 추가·변경 시
- `docs/{MEMBER,ORDER,INQUIRY}_STATUS_FSM.md`의 제외 조합과 이유를 먼저 확인하고, 설정·문서·`*StatusTransitionServiceTest`를 같이 고친다.

# PortOne server-sdk · KG이니시스

## 경계
- SDK는 `infra`에서만 import한다. domain은 `payment/port`의 인터페이스만 본다.
  - `PaymentGateway`(결제 조회·승인·취소, 결과는 SDK 타입 대신 `PgPayment`), `PaymentWebhookVerifier`(웹훅 서명 검증), `PaymentGatewayAvailability`(브레이커 상태), `PendingOrderQueue`(만료 지연 큐).
- 구현: `PaymentClientService`(PortOne 결제), `PlatformTransferClientService`(이니시스 파트너 등록·지급요청).

## 이렇게 쓴다
- 결제 승인·취소·조회는 응답에 결과가 필요하므로 동기 호출하되 **트랜잭션 밖**, 주문 락(`OrderStatusLock`) 안에서 호출하고 결과를 별도 트랜잭션으로 반영한다.
- 파트너 등록·수정·연락처 동기화·정산 지급요청은 응답에 결과가 필요 없으므로 Outbox(`outbox.INICIS` 큐, 단건 처리)로 보낸다.
- 정산 지급요청은 관리자 수동 트리거(`SettlementAdminService.requestPgTransfer`)만. PortOne 수기 이체 API는 쓰지 않는다.
- 웹훅은 중복·순서 뒤바뀜이 있다. 처리 전 서명 검증, 주문 락, 현재 상태 재조회 후 판단(`docs/TICKET_PURCHASE_FLOW_DEV.md`).
- 모든 PG 호출은 서킷 브레이커(`resilience4j.md`)를 거친다.
- 테스트에서 PG는 포트를 mock한다(실제 호출 없음).

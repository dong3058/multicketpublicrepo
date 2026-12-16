package com.yeogong.demo.event.event;

/**
 * 관리자 정산 지급요청 — 정산을 PROCESSING으로 바꾸는 트랜잭션 안에서 outbox에 적재되고, 소비측이 이니시스
 * 지급요청을 보낸 뒤 결과에 따라 상태를 바꾼다({@code SettlementTransferService.processTransfer}).
 *
 * @param settlementId 정산 id
 * @param requestId    이 메시지가 보낼 X-Request-ID — 소비 시점의 정산이 이 값으로 PROCESSING일 때만 처리해,
 *                     이전 차수에서 남은 메시지가 새 차수의 상태를 건드리지 않게 한다
 */
public record SettlementTransferEvent(Long settlementId, String requestId) {
}

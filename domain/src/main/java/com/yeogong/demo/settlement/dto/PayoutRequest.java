package com.yeogong.demo.settlement.dto;

import java.time.LocalDate;

/**
 * 이니시스 지급요청 한 건 — 정산 엔티티에서 네트워크 호출에 필요한 값만 떼어낸 것. 트랜잭션 밖에서 호출하므로
 * 지연 로딩이 필요 없는 값만 담는다.
 *
 * @param requestId X-Request-ID — 지급요청 시작 때 만들어 {@code Settlement#getTransferId()}에 저장된 값
 * @param idMall    판매자 ID — 창작자 회원 id 문자열
 * @param payDate   지급일자(dtPay)
 * @param amount    지급금액(amtSupply)
 */
public record PayoutRequest(String requestId, String idMall, LocalDate payDate, long amount) {
}

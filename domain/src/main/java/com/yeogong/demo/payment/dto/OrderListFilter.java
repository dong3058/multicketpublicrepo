package com.yeogong.demo.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "예매 내역 조회 기준 — 결제 상태로만 구분한다")
public enum OrderListFilter {

    /**
     * 결제 완료된 주문 전체 — 공연 시작 전/후 구분 없음.
     * 원래는 UPCOMING_SUCCESS(공연 시작 전)/PAST_SUCCESS(공연 시작 후)로 나뉘어 있었으나, 그 구분을
     * 도입한 이유가 코드·커밋·문서 어디에도 기록돼 있지 않아(git blame으로 원 커밋까지 확인했지만
     * "필터 추가했다"는 사실만 있었다) 굳이 유지할 필요가 없다고 판단해 하나로 합쳤다.
     */
    SUCCESS,

    /** CANCEL — 공연 시작 전후 구분 없이 취소(CANCEL)된 주문 전체. 결제 실패(FAIL) 주문은 노출하지 않는다 */
    CANCEL,

    /**
     * PENDING — 결제대기 주문은 사용자에게 노출하지 않아 항상 빈 목록을 돌려준다.
     * 기존 클라이언트 요청이 400으로 깨지지 않도록 값만 남겨 둔다.
     */
    @Deprecated
    @Schema(deprecated = true)
    PENDING
}

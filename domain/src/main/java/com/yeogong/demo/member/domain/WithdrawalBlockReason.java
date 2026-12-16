package com.yeogong.demo.member.domain;

/** 회원 탈퇴가 막히는 사유. 클라이언트가 사유별로 화면 문구·이동 버튼을 다르게 둘 수 있도록 코드로 내려준다. */
public enum WithdrawalBlockReason {
    /** 관객/창작자 공통 — 본인이 산 티켓 중 관람일이 지나지 않은 정상 예매가 있다. */
    UPCOMING_TICKET,
    /** 창작자 — 본인이 등록한 공연에 아직 예매 가능한 회차가 열려 있다. */
    ON_SALE_PERFORMANCE,
    /** 창작자 — 본인이 등록한 공연에 관객이 산 예매 중 관람일이 지나지 않은 건이 있다. */
    UPCOMING_AUDIENCE_RESERVATION
}

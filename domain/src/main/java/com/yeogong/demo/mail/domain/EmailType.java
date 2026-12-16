package com.yeogong.demo.mail.domain;


import com.yeogong.demo.member.port.MemberAuthStore;public enum EmailType {
    AUTH,
    // 동결 계정 해제용 인증코드 — 코드 저장은 발송 전에 RedisUserInfoService.issueFrozenAuthCode가 끝낸다.
    FROZEN_AUTH,
    MEMBER_STATUS_REJECT,
    TICKET_PAYMENT_SUCCESS,
    TICKET_CANCEL
}

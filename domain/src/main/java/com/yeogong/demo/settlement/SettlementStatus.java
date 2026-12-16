package com.yeogong.demo.settlement;

import com.yeogong.demo.outbox.InboxEventStatus;

/**
 * 정산 처리 상태. 정산 row 생성 시점엔 항상 {@code PENDING}이다. 지급요청을 한 번이라도 시작하면 관리자에게는
 * 진행중(PROCESSING)·성공(REQUESTED)·실패(FAILED, 이니시스 확인요망) 셋 중 하나로만 보인다.
 *
 * <pre>
 * PENDING ──관리자 지급요청──▶ PROCESSING ──이니시스 접수(SB01·SB05·EH06)──▶ REQUESTED
 *                               │   ▲
 *        거절·통신 오류(재시도 없이 DLQ)│   │관리자 재시도(새 X-Request-ID)
 *                               ▼   │
 *                              FAILED
 *
 * 관리자 결과 정정: PROCESSING·REQUESTED·FAILED 사이에서 REQUESTED ↔ FAILED로 직접 바꾼다(이니시스 송금결과 대조 후)
 * </pre>
 *
 * 이니시스 송금결과 조회는 지급요청 건별이 아니라 기간 단위로만 되므로, 이 시스템은 접수(REQUESTED)까지만 자동으로 추적한다.
 * 전이는 상태머신 없이 {@code SettlementRepository}의 조건부 UPDATE("기대 상태일 때만 변경")로 강제한다 —
 * spring-statemachine은 Member/TicketOrder/Inquiry 3개 엔티티만 쓰는 컨벤션(CLAUDE.md)을 따른다.
 */
public enum SettlementStatus {
    /** 지급요청 전. */
    PENDING,
    /** 지급요청 진행중 — outbox 메시지 소비(이니시스 지급요청)를 기다리거나 처리하는 중. 같은 정산에 대한 다른 요청은 거절된다. */
    PROCESSING,
    /** 성공 — 이니시스가 지급요청을 접수함(SB01·SB05, 또는 같은 X-Request-ID 중복 접수 EH06). */
    REQUESTED,
    /**
     * 실패(이니시스 확인요망) — 이니시스가 거절했거나 통신 오류로 접수 여부를 모르는 상태. 관리자가 이니시스 송금결과와 대조해
     * 재시도하거나 결과를 정정한다.
     */
    FAILED;

    /** 관리자 결과 정정 때 같은 시도의 지급요청 inbox를 맞출 상태 — 성공이면 끝난 것(DONE), 실패면 FAILED. */
    public InboxEventStatus toInboxStatus() {
        return switch (this) {
            case REQUESTED -> InboxEventStatus.DONE;
            case FAILED -> InboxEventStatus.FAILED;
            case PENDING, PROCESSING -> throw new IllegalStateException("결과 정정 대상 상태가 아닙니다: " + this);
        };
    }
}

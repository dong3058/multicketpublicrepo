package com.yeogong.demo.ticket;

/**
 * 티켓 종류 이름 — 좌석 위치·품질 차이를 나타내는 자유 텍스트이며 DB·엔티티·JSON 모두 문자열 그대로 다룬다.
 * 관람객에 따른 가격 차이는 티켓 종류가 아니라 할인({@link com.yeogong.demo.ticket.entity.Discount})으로 표현한다.
 *
 * <p>예전 enum의 이름("NORMAL")이 DB와 API에 그대로 쓰이고 있어, 기본 종류의 값도 같은 문자열을 유지한다.</p>
 */
public final class TicketType {

    public static final String NORMAL = "NORMAL";

    /** ticket_info·ticket_pur_chase_log의 ticket_type 컬럼 길이. */
    public static final int MAX_LENGTH = 30;

    private TicketType() {
    }
}

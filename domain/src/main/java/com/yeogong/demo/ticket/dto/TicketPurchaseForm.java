package com.yeogong.demo.ticket.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 예매 요청이 구매 서비스에 넘겨주는 값 — v1({@link TicketPurchaseRequest}, 주문 전체에 할인 하나)과
 * v3({@link TicketPurchaseRequestV3}, 줄마다 할인 하나)이 같은 구매 흐름을 공유하도록 둘 다 구현한다.
 */
public interface TicketPurchaseForm {

    Long getTicketDateId();

    Long getPerformanceId();

    /** 주문 줄 목록. 구매 항목이 없으면 빈 목록. */
    List<TicketPurchaseLine> toPurchaseLines();

    String getBuyerName();

    LocalDate getBuyerBirthDate();

    String getBuyerEmail();

    String getBuyerPhoneNumber();
}

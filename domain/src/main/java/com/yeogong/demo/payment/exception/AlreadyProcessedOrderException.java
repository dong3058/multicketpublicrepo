package com.yeogong.demo.payment.exception;

/**
 * 이미 처리 완료된 주문에 대해 재처리가 시도될 때 발생하는 예외.
 *
 * <p>{@link com.yeogong.demo.ticket.exception.TicketException}을 상속하지 않으므로
 * {@code catch (TicketException e)} 블록에 잡히지 않고
 * 호출 스택 밖으로 그대로 전파된다.</p>
 */
public class AlreadyProcessedOrderException extends RuntimeException {

    public AlreadyProcessedOrderException(String message) {
        super(message);
    }
}

package com.yeogong.demo.payment.exception;

import com.yeogong.demo.ticket.exception.TicketException;

public class InvalidOrderStatusTransitionException extends TicketException {

    public InvalidOrderStatusTransitionException(String message) {
        super(message);
    }
}

package com.yeogong.demo.outbox.exception;

public class InvalidInboxEventStatusTransitionException extends IllegalArgumentException {

    public InvalidInboxEventStatusTransitionException(String message) {
        super(message);
    }
}

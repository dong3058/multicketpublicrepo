package com.yeogong.demo.payment.dto;

public class PaymentException extends RuntimeException {
    public PaymentException(String message) {
        super(message);
    }
}

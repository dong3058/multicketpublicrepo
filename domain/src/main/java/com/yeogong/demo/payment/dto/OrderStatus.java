package com.yeogong.demo.payment.dto;

public enum OrderStatus {
    READY, IN_PROGRESS, WAITING_FOR_DEPOSIT,
    DONE, CANCELED, PARTIAL_CANCELED, ABORTED, EXPIRED
}

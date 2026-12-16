package com.yeogong.demo.inquiry.exception;

public class InvalidInquiryStatusTransitionException extends IllegalArgumentException {

    public InvalidInquiryStatusTransitionException(String message) {
        super(message);
    }
}

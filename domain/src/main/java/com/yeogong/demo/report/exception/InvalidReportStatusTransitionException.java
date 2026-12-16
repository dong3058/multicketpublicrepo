package com.yeogong.demo.report.exception;

/** PENDING이 아닌 신고를 다시 처리(COMPLETE/REJECT)하려고 할 때 던진다. */
public class InvalidReportStatusTransitionException extends IllegalArgumentException {

    public InvalidReportStatusTransitionException(String message) {
        super(message);
    }
}

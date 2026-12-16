package com.yeogong.demo.outbox.exception;

// 재실행이 안전하다고 확인된 타입(InboxEventService.RETRY_SAFE_TYPES) 외의 eventType으로 재실행을
// 요청한 경우. 나머지는 재실행 대신 acknowledge(확인만)로 유도한다.
public class UnsupportedInboxEventRetryException extends IllegalArgumentException {

    public UnsupportedInboxEventRetryException(String message) {
        super(message);
    }
}

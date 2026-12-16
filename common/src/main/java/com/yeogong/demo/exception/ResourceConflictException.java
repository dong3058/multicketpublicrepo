package com.yeogong.demo.exception;

/** 이미 존재하는 리소스를 다시 등록하려는 등, 현재 상태와 요청이 충돌하는 경우 — 409로 처리된다. */
public class ResourceConflictException extends RuntimeException {

    public ResourceConflictException(String message) {
        super(message);
    }
}

package com.yeogong.demo.member.exception;

public class InvalidMemberStatusTransitionException extends IllegalArgumentException {

    public InvalidMemberStatusTransitionException(String message) {
        super(message);
    }
}

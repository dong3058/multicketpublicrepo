package com.yeogong.demo.util.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 메서드 실행 전에 이메일 인증을 확인한다 — {@code EmailVerifiedAop}가 처리한다.
 *
 * <ul>
 *     <li>{@link #authCode()}가 비어 있으면: {@code /mail/verify}로 미리 완료해 둔 인증 완료 플래그를 원자적으로
 *     확인·소비한다(회원가입, 이메일 변경, 비밀번호 재설정). 플래그가 없으면 "이메일 인증이 되지않았습니다" 예외.
 *     어느 플래그를 보는지는 {@link #passwordReset()}이 결정한다.</li>
 *     <li>{@link #authCode()}가 지정되면: 메일로 받은 인증코드를 그 자리에서 검증하고 인증 완료로 표시한다
 *     (동결 해제). 코드가 틀리면 "인증코드가 올바르지 않습니다." 예외.</li>
 * </ul>
 *
 * <p>둘 다 Redis만 보는 검증이라 DB 트랜잭션이 필요 없다 — 애스펙트가 트랜잭션 프록시보다 먼저 실행되도록
 * 순서를 잡아 두었으므로, 대상 메서드가 {@code @Transactional}이어도 트랜잭션이 열리기 전에 끝난다.</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface EmailVerified {

    /** 인증 대상 이메일 SpEL 표현식 (예: "#request.email"). */
    String email();

    /** 인증코드 SpEL 표현식 (예: "#authCode"). 비어 있으면 인증 완료 플래그 소비 방식으로 동작한다. */
    String authCode() default "";

    /**
     * {@link #authCode()}가 비어 있을 때만 의미가 있다. {@code true}면 회원가입/이메일 변경과 공유하는
     * 플래그가 아니라 {@code POST /mail/verify}에 {@code forPasswordReset=true}로 저장된 비밀번호
     * 재설정 전용 플래그를 확인·소비한다 — 다른 목적으로 받은 인증 완료 상태로 비밀번호를 바꿀 수
     * 없게 하기 위함이다.
     */
    boolean passwordReset() default false;
}

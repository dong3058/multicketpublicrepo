package com.yeogong.demo.util.aop;

import org.springframework.core.Ordered;

/**
 * 커스텀 애스펙트와 트랜잭션 어드바이저의 실행 순서. 값이 작을수록 바깥(먼저 진입, 나중에 빠져나옴)이다.
 *
 * <p>순서를 명시하지 않으면 전부 {@code LOWEST_PRECEDENCE}로 같아져 트랜잭션과의 앞뒤가 보장되지 않는다.
 * 또 {@code HIGHEST_PRECEDENCE}는 Spring이 체인 맨 앞에 두는 {@code ExposeInvocationInterceptor}와 겹친다 —
 * 그 인터셉터보다 먼저 실행된 애스펙트는 {@code @annotation(x)} 같은 인자 바인딩에 필요한 현재 호출 정보를
 * 찾지 못해 "Required to bind 2 arguments, but only bound 1 (JoinPointMatch was NOT bound in invocation)"로
 * 실패한다(EmailVerifiedAop가 실제로 이 문제를 냈다). 그래서 커스텀 애스펙트는 전부 {@code HIGHEST_PRECEDENCE + 1}
 * 부터 시작한다.</p>
 *
 * <pre>
 *  ExposeInvocationInterceptor (Spring, HIGHEST_PRECEDENCE)
 *   └ EMAIL_VERIFIED      — Redis만 보는 이메일 인증. DB 트랜잭션 전에 끝낸다
 *     └ RATE_LIMIT        — 가장 싸게 거절할 수 있는 요청 수 제한
 *       └ ACCESS_CHECK    — 작성자/계좌 인증 등 권한·자격 검사
 *         └ DISTRIBUTED_LOCK — 락은 반드시 트랜잭션보다 바깥(커밋 후 해제)
 *           └ (Resilience4j @CircuitBreaker, 기본 LOWEST - 3)
 *             └ TRANSACTION
 *               └ USER_LOG — 성공 반환 직후 트랜잭션 안에서 outbox 적재
 * </pre>
 */
public final class AopOrder {

    public static final int EMAIL_VERIFIED = Ordered.HIGHEST_PRECEDENCE + 1;
    public static final int RATE_LIMIT = Ordered.HIGHEST_PRECEDENCE + 2;
    public static final int ACCESS_CHECK = Ordered.HIGHEST_PRECEDENCE + 3;
    public static final int DISTRIBUTED_LOCK = Ordered.HIGHEST_PRECEDENCE + 4;
    public static final int TRANSACTION = Ordered.LOWEST_PRECEDENCE - 1;
    public static final int USER_LOG = Ordered.LOWEST_PRECEDENCE;

    private AopOrder() {
    }
}

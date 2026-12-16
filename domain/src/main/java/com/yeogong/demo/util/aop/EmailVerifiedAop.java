package com.yeogong.demo.util.aop;

import com.yeogong.demo.exception.AccessForbiddenException;

import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.util.annotation.EmailVerified;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.annotation.Order;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;

/**
 * {@link EmailVerified} 처리 — 회원가입·이메일 변경·동결 해제·비밀번호 재설정이 공통으로 쓰는 이메일 인증 확인.
 *
 * <p>{@link AopOrder#EMAIL_VERIFIED}로 트랜잭션 어드바이저보다 바깥에서 실행된다 — {@code HIGHEST_PRECEDENCE}
 * 그대로 두면 ExposeInvocationInterceptor와 순서가 겹쳐 인자 바인딩이 실패하므로 그 다음 값을 쓴다(AopOrder 참고).
 * Redis만 보는 검증을 DB 트랜잭션이 열리기 전에 끝내, 인증 실패 요청이 커넥션을 잡지 않게 한다. 예전엔 각
 * 서비스 메서드가 {@code @Transactional} 안에서 Redis 플래그를 직접 확인했다.</p>
 *
 * <p>인증 플래그 소비는 Redis라 롤백되지 않는다 — 이후 DB 처리가 실패하면 사용자는 이메일 인증을 다시 해야
 * 한다(트랜잭션 안에서 확인하던 예전에도 같았다).</p>
 */
@Aspect
@Component
@Order(AopOrder.EMAIL_VERIFIED)
@RequiredArgsConstructor
public class EmailVerifiedAop {

    private final MemberAuthStore redisUserInfoService;

    @Around("@annotation(emailVerified)")
    public Object verify(ProceedingJoinPoint joinPoint, EmailVerified emailVerified) throws Throwable {
        EvaluationContext context = buildContext(joinPoint);
        String email = evaluate(emailVerified.email(), context);

        if (emailVerified.authCode().isEmpty()) {
            boolean verified = emailVerified.passwordReset()
                    ? redisUserInfoService.checkAndDeletePasswordResetVerified(email)
                    : redisUserInfoService.checkAndDeleteEmailVerified(email);
            if (!verified) {
                throw new AccessForbiddenException("이메일 인증이 되지않았습니다");
            }
        } else {
            redisUserInfoService.checkAuthCodeAndMarkVerified(email, evaluate(emailVerified.authCode(), context));
        }
        return joinPoint.proceed();
    }

    private EvaluationContext buildContext(ProceedingJoinPoint joinPoint) {
        Method method = ((MethodSignature) joinPoint.getSignature()).getMethod();
        String[] paramNames = new DefaultParameterNameDiscoverer().getParameterNames(method);
        Object[] args = joinPoint.getArgs();
        EvaluationContext context = new StandardEvaluationContext();
        if (paramNames != null) {
            for (int i = 0; i < paramNames.length; i++) {
                context.setVariable(paramNames[i], args[i]);
            }
        }
        return context;
    }

    private String evaluate(String expression, EvaluationContext context) {
        return new SpelExpressionParser().parseExpression(expression).getValue(context, String.class);
    }
}

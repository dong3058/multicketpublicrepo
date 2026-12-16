package com.yeogong.demo.util.aop;

import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.util.annotation.EmailVerified;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link EmailVerifiedAop} — 조인포인트를 직접 만들어 {@code verify()}를 호출해, 인증 확인이 본문 실행
 * ({@code proceed()}) 전에 일어나고 실패하면 본문이 실행되지 않는지 검증한다. SpEL 파라미터 이름 해석은 실제
 * 메서드 리플렉션({@code -parameters} 컴파일 옵션)으로 한다.
 */
@ExtendWith(MockitoExtension.class)
class EmailVerifiedAopTest {

    private static final String EMAIL = "user@test.com";

    @Mock private RedisUserInfoService redisUserInfoService;
    @InjectMocks private EmailVerifiedAop emailVerifiedAop;

    @Test
    @DisplayName("인증 완료 플래그가 있으면 소비한 뒤 본문(proceed)을 실행한다")
    void flagPresent_consumesAndProceeds() throws Throwable {
        when(redisUserInfoService.checkAndDeleteEmailVerified(EMAIL)).thenReturn(true);
        ProceedingJoinPoint joinPoint = joinPointFor("consumeFlag", new Object[]{new Request(EMAIL)}, Request.class);

        emailVerifiedAop.verify(joinPoint, annotationOf("consumeFlag", Request.class));

        verify(joinPoint).proceed();
    }

    @Test
    @DisplayName("인증 완료 플래그가 없으면 예외를 던지고 본문을 실행하지 않는다")
    void flagMissing_throwsWithoutProceeding() throws Throwable {
        when(redisUserInfoService.checkAndDeleteEmailVerified(EMAIL)).thenReturn(false);
        ProceedingJoinPoint joinPoint = joinPointFor("consumeFlag", new Object[]{new Request(EMAIL)}, Request.class);

        assertThatThrownBy(() -> emailVerifiedAop.verify(joinPoint, annotationOf("consumeFlag", Request.class)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("이메일 인증이 되지않았습니다");

        verify(joinPoint, never()).proceed();
    }

    @Test
    @DisplayName("passwordReset=true면 공용 플래그가 아니라 비밀번호 재설정 전용 플래그를 소비한 뒤 본문을 실행한다")
    void passwordResetFlagPresent_consumesDedicatedFlag_andProceeds() throws Throwable {
        when(redisUserInfoService.checkAndDeletePasswordResetVerified(EMAIL)).thenReturn(true);
        ProceedingJoinPoint joinPoint = joinPointFor("consumeFlagForPasswordReset", new Object[]{new Request(EMAIL)}, Request.class);

        emailVerifiedAop.verify(joinPoint, annotationOf("consumeFlagForPasswordReset", Request.class));

        verify(redisUserInfoService, never()).checkAndDeleteEmailVerified(anyString());
        verify(joinPoint).proceed();
    }

    @Test
    @DisplayName("passwordReset=true인데 전용 플래그가 없으면 예외를 던지고, 공용 플래그는 보지 않는다")
    void passwordResetFlagMissing_throwsWithoutProceeding() throws Throwable {
        when(redisUserInfoService.checkAndDeletePasswordResetVerified(EMAIL)).thenReturn(false);
        ProceedingJoinPoint joinPoint = joinPointFor("consumeFlagForPasswordReset", new Object[]{new Request(EMAIL)}, Request.class);

        assertThatThrownBy(() -> emailVerifiedAop.verify(joinPoint, annotationOf("consumeFlagForPasswordReset", Request.class)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("이메일 인증이 되지않았습니다");

        verify(redisUserInfoService, never()).checkAndDeleteEmailVerified(anyString());
        verify(joinPoint, never()).proceed();
    }

    @Test
    @DisplayName("authCode가 지정되면 인증코드를 검증·표시한 뒤 본문을 실행하고, 플래그 소비는 하지 않는다")
    void authCode_verifiesCodeAndProceeds() throws Throwable {
        ProceedingJoinPoint joinPoint = joinPointFor("verifyCode", new Object[]{EMAIL, "123456"}, String.class, String.class);

        emailVerifiedAop.verify(joinPoint, annotationOf("verifyCode", String.class, String.class));

        verify(redisUserInfoService).checkAuthCodeAndMarkVerified(EMAIL, "123456");
        verify(redisUserInfoService, never()).checkAndDeleteEmailVerified(anyString());
        verify(joinPoint).proceed();
    }

    @Test
    @DisplayName("인증코드가 틀리면 예외를 그대로 전파하고 본문을 실행하지 않는다")
    void wrongAuthCode_throwsWithoutProceeding() throws Throwable {
        doThrow(new RuntimeException("인증코드가 올바르지 않습니다."))
                .when(redisUserInfoService).checkAuthCodeAndMarkVerified(EMAIL, "000000");
        ProceedingJoinPoint joinPoint = joinPointFor("verifyCode", new Object[]{EMAIL, "000000"}, String.class, String.class);

        assertThatThrownBy(() -> emailVerifiedAop.verify(joinPoint, annotationOf("verifyCode", String.class, String.class)))
                .hasMessageContaining("인증코드가 올바르지 않습니다");

        verify(joinPoint, never()).proceed();
    }

    @Test
    @DisplayName("트랜잭션 어드바이저보다 바깥, ExposeInvocationInterceptor(HIGHEST_PRECEDENCE)보다는 안쪽 순서로 선언돼 있다")
    void aspectRunsBeforeTransaction() {
        Order order = EmailVerifiedAop.class.getAnnotation(Order.class);

        assertThat(order).isNotNull();
        assertThat(order.value()).isEqualTo(AopOrder.EMAIL_VERIFIED)
                .isGreaterThan(Ordered.HIGHEST_PRECEDENCE)
                .isLessThan(AopOrder.TRANSACTION);
    }

    private ProceedingJoinPoint joinPointFor(String methodName, Object[] args, Class<?>... paramTypes) throws Exception {
        Method method = Target.class.getMethod(methodName, paramTypes);
        MethodSignature signature = mock(MethodSignature.class);
        when(signature.getMethod()).thenReturn(method);
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getSignature()).thenReturn(signature);
        when(joinPoint.getArgs()).thenReturn(args);
        return joinPoint;
    }

    private EmailVerified annotationOf(String methodName, Class<?>... paramTypes) throws Exception {
        return Target.class.getMethod(methodName, paramTypes).getAnnotation(EmailVerified.class);
    }

    public record Request(String email) {
    }

    public static class Target {
        @EmailVerified(email = "#request.email")
        public void consumeFlag(Request request) {
        }

        @EmailVerified(email = "#request.email", passwordReset = true)
        public void consumeFlagForPasswordReset(Request request) {
        }

        @EmailVerified(email = "#email", authCode = "#authCode")
        public void verifyCode(String email, String authCode) {
        }
    }
}

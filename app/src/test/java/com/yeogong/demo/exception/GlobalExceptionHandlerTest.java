package com.yeogong.demo.exception;

import com.yeogong.demo.util.ApiResponseUtil;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GlobalExceptionHandler.handleCallNotPermittedException 검증.
 *
 * <p>PortOneAvailabilityGuard의 사전 체크와 실제 PaymentClientService 호출 사이의 레이스
 * 컨디션에서 resilience4j AOP 프록시가 던지는 예외를 어떻게 응답하는지가 대상이다 —
 * 버그가 아니라 예상 가능한 타이밍 문제라 log.error/Sentry가 아닌 log.warn으로만 남기고,
 * TicketException(게이트가 정상적으로 막은 경우, 400)과 톤은 맞추되 503으로 구분한다.</p>
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("CallNotPermittedException → 503, TicketException과 동일한 톤의 메시지")
    void callNotPermittedException_returns503WithFriendlyMessage() {
        CircuitBreaker circuitBreaker = CircuitBreakerRegistry.ofDefaults().circuitBreaker("portOne");
        CallNotPermittedException exception =
                CallNotPermittedException.createCallNotPermittedException(circuitBreaker);

        ResponseEntity<ApiResponseUtil<Void>> response = handler.handleCallNotPermittedException(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMsg()).contains("결제 서비스가 일시적으로 원활하지 않습니다");
    }
}

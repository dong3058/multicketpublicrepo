package com.yeogong.demo.config.mq;

import com.rabbitmq.client.Channel;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.aop.ProxyMethodInvocation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * batchRetryOperationsInterceptor의 재시도 제외 — 지급요청처럼 다시 보내면 안 되는 처리는 AmqpRejectAndDontRequeueException으로
 * 실패를 알리고, 인터셉터는 이를(컨테이너가 감싼 원인 안에 있어도) 다시 시도하지 않고 곧바로 DLX로 보낸다.
 */
@DisplayName("batchRetryOperationsInterceptor — AmqpRejectAndDontRequeueException은 재시도하지 않는다")
class BatchRetryNoRetryExceptionTest {

    private final MethodInterceptor interceptor = new RabbitmqConfig().batchRetryOperationsInterceptor();

    @Test
    @DisplayName("리스너가 AmqpRejectAndDontRequeueException을 던지면 1번만 시도하고 DLX로 보낸다")
    void direct_notRetried() throws Throwable {
        ProxyMethodInvocation invocation = failingInvocation(new AmqpRejectAndDontRequeueException("지급요청 실패"));

        assertThatThrownBy(() -> interceptor.invoke(invocation)).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(invocation, times(1)).proceed();
    }

    @Test
    @DisplayName("컨테이너가 다른 예외로 감싸 올려도 원인을 따라가 1번만 시도한다")
    void wrapped_notRetried() throws Throwable {
        ProxyMethodInvocation invocation = failingInvocation(
                new RuntimeException("리스너 실패", new AmqpRejectAndDontRequeueException("지급요청 실패")));

        assertThatThrownBy(() -> interceptor.invoke(invocation)).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(invocation, times(1)).proceed();
    }

    private ProxyMethodInvocation failingInvocation(RuntimeException failure) throws Throwable {
        ProxyMethodInvocation invocation = mock(ProxyMethodInvocation.class);
        when(invocation.getArguments()).thenReturn(new Object[]{mock(Channel.class),
                new Message("{}".getBytes(), new MessageProperties())});
        when(invocation.invocableClone()).thenReturn(invocation);
        when(invocation.getMethod()).thenReturn(Object.class.getMethod("toString"));
        when(invocation.proceed()).thenThrow(failure);
        return invocation;
    }
}

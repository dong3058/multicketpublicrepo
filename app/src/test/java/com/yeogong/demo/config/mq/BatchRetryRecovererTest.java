package com.yeogong.demo.config.mq;

import com.rabbitmq.client.Channel;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.aop.ProxyMethodInvocation;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 컨테이너 advice chain에 붙는 batchRetryOperationsInterceptor가 재시도를 다 쓴 뒤 단건·배치 모두
 * AmqpRejectAndDontRequeueException을 던지는지 본다 — 이 예외라야 컨테이너가 requeue 없이 거부해 DLX로 보낸다.
 * spring-retry의 MethodInvocationRecoverer는 인자 배열을 그대로 받으므로 단건 리스너(outbox.INICIS/MEMBER)와 배치
 * 리스너가 같은 인터셉터를 공유해도 둘 다 이 경로를 탄다.
 */
@DisplayName("batchRetryOperationsInterceptor — 재시도 소진 후 DLX 이동")
class BatchRetryRecovererTest {

    private final MethodInterceptor interceptor = new RabbitmqConfig().batchRetryOperationsInterceptor();

    @Test
    @DisplayName("배치 리스너가 계속 실패하면 2번 시도한 뒤 AmqpRejectAndDontRequeueException을 던진다")
    void batchListener_exhausted_rejectsWithoutRequeue() throws Throwable {
        List<Message> batch = List.of(message(), message());
        ProxyMethodInvocation invocation = failingInvocation(batch);

        assertThatThrownBy(() -> interceptor.invoke(invocation))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(invocation, times(2)).proceed();
    }

    @Test
    @DisplayName("단건 리스너가 계속 실패하면 2번 시도한 뒤 AmqpRejectAndDontRequeueException을 던진다")
    void singleListener_exhausted_rejectsWithoutRequeue() throws Throwable {
        ProxyMethodInvocation invocation = failingInvocation(message());

        assertThatThrownBy(() -> interceptor.invoke(invocation))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(invocation, times(2)).proceed();
    }

    // 컨테이너가 advice chain을 부를 때와 같은 인자 모양(channel, 메시지 또는 메시지 목록)으로, 매번 실패하는 호출을 만든다.
    private ProxyMethodInvocation failingInvocation(Object data) throws Throwable {
        ProxyMethodInvocation invocation = mock(ProxyMethodInvocation.class);
        when(invocation.getArguments()).thenReturn(new Object[]{mock(Channel.class), data});
        when(invocation.invocableClone()).thenReturn(invocation);
        // 인터셉터가 재시도 컨텍스트 이름을 만들 때 호출 대상 메서드를 읽는다 — 실제로는 리스너 호출 메서드다.
        when(invocation.getMethod()).thenReturn(Object.class.getMethod("toString"));
        when(invocation.proceed()).thenThrow(new RuntimeException("처리 실패"));
        return invocation;
    }

    private Message message() {
        return new Message("{}".getBytes(), new MessageProperties());
    }
}

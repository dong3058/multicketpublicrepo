package com.yeogong.demo.config.mq;

import com.yeogong.demo.s3file.listener.R2UploadVerificationListener;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.retry.policy.SimpleRetryPolicy;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 업로드 검증 큐({@link MqConstants#UPLOAD_VERIFICATION_QUEUE})를 선언하고 소비 컨테이너를 띄운다.
 *
 * <p>이미지 전체 디코딩은 CPU·메모리를 많이 쓰는데 API 서버와 같은 JVM에서 돈다. 그래서 prefetch 1, 소비자 1개(늘리지 않음)로
 * 한 번에 한 파일만 차례로 처리한다 — 업로드가 몰려도 디코딩이 API 요청 처리 스레드·힙을 잠식하지 않고 큐에 쌓였다가 순서대로
 * 처리된다.</p>
 *
 * <p>큐에 DLX를 걸지 않는다. DLQ 소비(RabbitMqManager)는 outbox 메시지가 아니면 알림 실패로 기록하는데, 이 큐 메시지는
 * outbox·inbox 행이 없다. 재시도를 다 쓴 메시지는 key를 로그로 남기고 버린다 — 해당 파일은 확인되지 않은 상태로 남는다.</p>
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class UploadVerificationMqConfig {

    private static final int PREFETCH = 1;
    private static final int CONSUMERS = 1;
    private static final int MAX_ATTEMPTS = 2;

    private final CachingConnectionFactory connectionFactory;
    private final RabbitAdmin rabbitAdmin;
    private final R2UploadVerificationListener listener;

    private SimpleMessageListenerContainer container;

    @PostConstruct
    public void setting() {
        rabbitAdmin.declareQueue(createQueue());

        container = new SimpleMessageListenerContainer(connectionFactory);
        container.setMessageListener(listener);
        container.addQueueNames(MqConstants.UPLOAD_VERIFICATION_QUEUE);
        container.setPrefetchCount(PREFETCH);
        container.setConcurrentConsumers(CONSUMERS);
        container.setMaxConcurrentConsumers(CONSUMERS);
        container.setAcknowledgeMode(AcknowledgeMode.AUTO);
        container.setConsumerBatchEnabled(false);
        container.setAdviceChain(retryInterceptor());
        // 재시도를 다 쓴 메시지를 큐로 되돌리지 않는다 — 되돌리면 같은 실패를 끝없이 반복한다.
        container.setDefaultRequeueRejected(false);
        container.setRecoveryInterval(30000L);
        container.start();
    }

    @PreDestroy
    public void stop() {
        if (container != null) {
            container.stop();
        }
    }

    // quorum 큐로 선언한다 — 디코딩 중 프로세스가 죽으면(OOM·강제 종료) 앱 안의 재시도 횟수도 함께 사라져 같은 파일이 같은
    // 죽음을 반복할 수 있다. quorum 큐는 브로커가 전달 횟수를 세어 한도를 넘으면 버린다.
    private Queue createQueue() {
        return QueueBuilder.durable(MqConstants.UPLOAD_VERIFICATION_QUEUE)
                .quorum()
                .deliveryLimit(MqConstants.OUTBOX_QUEUE_DELIVERY_LIMIT)
                .build();
    }

    // 공용 batchRetryOperationsInterceptor와 같은 횟수·간격이지만, 소진 시 어떤 파일이 버려졌는지 남기려고 따로 만든다.
    private RetryOperationsInterceptor retryInterceptor() {
        ExponentialBackOffPolicy backOffPolicy = new ExponentialBackOffPolicy();
        backOffPolicy.setInitialInterval(1000);
        backOffPolicy.setMultiplier(3.0);
        return RetryInterceptorBuilder.stateless()
                .retryPolicy(new SimpleRetryPolicy(MAX_ATTEMPTS,
                        Map.of(AmqpRejectAndDontRequeueException.class, false), true, true))
                .backOffPolicy(backOffPolicy)
                .recoverer((message, cause) -> {
                    log.error("업로드 검증 재시도 소진 - 메시지 폐기(파일 미확인으로 남음). body={}, reason={}",
                            new String(message.getBody(), StandardCharsets.UTF_8), cause.getMessage());
                    throw new AmqpRejectAndDontRequeueException("업로드 검증 재시도 소진", cause);
                })
                .build();
    }
}

package com.yeogong.demo.config.mq;

import com.rabbitmq.client.ShutdownSignalException;
import io.sentry.Sentry;
import io.sentry.SentryLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionListener;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.RetryCallback;
import org.springframework.retry.RetryContext;
import org.springframework.retry.RetryListener;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.retry.interceptor.RetryInterceptorBuilder;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Configuration
@RequiredArgsConstructor
@Slf4j
public class RabbitmqConfig {
    @Value("${spring.rabbitmq.host}")
    private String hostname;

    @Value("${spring.rabbitmq.port}")
    private int port;

    @Value("${spring.rabbitmq.username}")
    private String username;

    @Value("${spring.rabbitmq.password}")
    private String password;

    private AtomicBoolean disconnected = new AtomicBoolean(false);

    @Bean
    public CachingConnectionFactory connectionFactory(){
        CachingConnectionFactory connectionFactory=new CachingConnectionFactory(hostname,port);
        connectionFactory.setUsername(username);
        connectionFactory.setPassword(password);
        connectionFactory.setRequestedHeartBeat(60);
        connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        connectionFactory.setPublisherReturns(true);

        connectionFactory.addConnectionListener(new ConnectionListener() {
            @Override
            public void onCreate(Connection connection) {
                // 연결 성공 (최초 or 재연결)
                log.info("RabbitMQ 연결 성공");
                disconnected.compareAndSet(true, false);
            }

            @Override
            public void onShutDown(ShutdownSignalException signal) {
                if(disconnected.compareAndSet(false, true)) {
                    log.info("RabbitMQ 연결 끊김: {}", signal.getMessage());
                    try {
                        Sentry.withScope(scope -> {
                            scope.setLevel(SentryLevel.ERROR);
                            scope.setTag("component", "rabbitmq");
                            Sentry.captureMessage("RabbitMQ 연결 끊김: " + signal.getMessage());
                        });
                    } catch (Exception e) {
                        log.warn("Sentry 전송 실패: {}", e.getMessage());
                    }
                }
            }
        });

        return connectionFactory;
    }

    @Bean
    public RabbitAdmin rabbitAdmin(){
        return new RabbitAdmin(connectionFactory());
    }


    @Bean
    public RabbitTemplate rabbitTemplate() {
        RabbitTemplate rabbitTemplate=new RabbitTemplate(connectionFactory());
        rabbitTemplate.setMessageConverter(new Jackson2JsonMessageConverter());
        rabbitTemplate.setMandatory(true);

        rabbitTemplate.setConfirmCallback((data,ack,cause)->{
            String id=data==null ? "unknwon": data.getId();

            if(ack){

                log.info("메시지 전송 성공:{}", id);

            }
            else{
                log.info("메시지 전송 실패:{}-{}",id,cause);
            }
        });

        rabbitTemplate.setReturnsCallback((returnedMessage)->{
            log.info("라우팅 실패된 메시지:{}-{}",
                    returnedMessage.getExchange(),returnedMessage.getRoutingKey());
        });

        rabbitTemplate.setRetryTemplate(RetryTemplate.builder()
                .maxAttempts(3)
                .exponentialBackoff(1000L,2.0,8000L)
                .retryOn(AmqpConnectException.class)  // TCP 연결 실패
                .retryOn(AmqpIOException.class)       // IO 오류
                .withListener(new RetryListener() {
                    @Override
                    public <T, E extends Throwable> void onSuccess(RetryContext context, RetryCallback<T, E> callback, T result) {
                        log.info("retry 성공:{}",context.getRetryCount());
                    }
                    @Override
                    public <T, E extends Throwable> void onError(RetryContext context, RetryCallback<T, E> callback, Throwable throwable) {
                        log.info("retry 실패:{}",context.getRetryCount(),context.getLastThrowable().getMessage());
                    }
                })
                .build());
        rabbitTemplate.setRecoveryCallback((context -> {
            log.info("리커버리 context 작동:{}", context.getLastThrowable().getMessage());
            return null;
        }
        ));

        return rabbitTemplate;
    }

    @Bean(name ="batchRetryOperationsInterceptor")
    public RetryOperationsInterceptor batchRetryOperationsInterceptor(){
        ExponentialBackOffPolicy backOffPolicy = new ExponentialBackOffPolicy();
        backOffPolicy.setInitialInterval(1000);
        backOffPolicy.setMultiplier(3.0);
        return RetryInterceptorBuilder.stateless()
                // AmqpRejectAndDontRequeueException은 다시 시도하지 않고 곧바로 DLX로 보낸다 — 같은 요청을 다시 보내면 안 되는
                // 처리(정산 지급요청)가 이 예외로 실패를 알린다. 리스너 예외는 컨테이너가 감싸서 올리므로 원인까지 따라가 판별한다.
                .retryPolicy(new SimpleRetryPolicy(2,
                        Map.of(AmqpRejectAndDontRequeueException.class, false), true, true))
                .backOffPolicy(backOffPolicy)
                .recoverer((message, cause) -> {
                    log.error("재시도 고갈, DLX로 이동 - reason:{}", cause.getMessage());
                    // 재시도 소진 후 reject(requeue=false) 시켜 큐에 설정된 x-dead-letter-exchange로 브로커가 자동 이동시키게 한다.
                    throw new AmqpRejectAndDontRequeueException("재시도 소진", cause);
                })
                .build();
    }
}

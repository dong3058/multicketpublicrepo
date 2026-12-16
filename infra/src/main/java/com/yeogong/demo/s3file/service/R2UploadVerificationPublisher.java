package com.yeogong.demo.s3file.service;

import com.yeogong.demo.config.mq.MqConstants;
import com.yeogong.demo.s3file.event.R2ObjectUploadEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 업로드 완료 웹훅을 받은 즉시 업로드 검증 큐({@link MqConstants#UPLOAD_VERIFICATION_QUEUE})에 key를 넣는다.
 *
 * <p>outbox를 거치지 않는다 — 웹훅에는 함께 커밋할 DB 변경이 없어서 outbox 적재가 주던 "도메인 변경과 같은 커밋" 보장이
 * 필요 없다. 대신 브로커 확인(publisher confirm)을 기다려, 받지 못하면 예외로 웹훅에 실패를 돌려준다 — 웹훅을 보낸 쪽이
 * 다시 보내게 해서 유실을 막는다.</p>
 */
@Component
@RequiredArgsConstructor
public class R2UploadVerificationPublisher {

    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final RabbitTemplate rabbitTemplate;

    public void publish(R2ObjectUploadEvent event) {
        CorrelationData correlation = new CorrelationData(UUID.randomUUID().toString());
        // 기본 exchange("")는 큐 이름을 라우팅 키로 바로 그 큐에 넣는다.
        rabbitTemplate.convertAndSend("", MqConstants.UPLOAD_VERIFICATION_QUEUE, event, correlation);

        CorrelationData.Confirm confirm;
        try {
            confirm = correlation.getFuture().get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("업로드 검증 큐 발행 확인 대기 중 중단 - key=" + event.key(), e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("업로드 검증 큐 발행 확인 실패 - key=" + event.key(), e);
        }
        if (!confirm.isAck()) {
            throw new IllegalStateException("업로드 검증 큐 발행을 브로커가 거부함 - key=" + event.key()
                    + ", reason=" + confirm.getReason());
        }
        // 큐가 없어 라우팅되지 못한 메시지도 브로커는 ack를 준다 — mandatory 반환 여부를 따로 본다.
        if (correlation.getReturned() != null) {
            throw new IllegalStateException("업로드 검증 큐로 라우팅되지 않음 - key=" + event.key()
                    + ", replyText=" + correlation.getReturned().getReplyText());
        }
    }
}

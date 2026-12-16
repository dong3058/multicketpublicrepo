package com.yeogong.demo.s3file.listener;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.s3file.event.R2ObjectUploadEvent;
import com.yeogong.demo.s3file.service.S3UploadVerificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * 업로드 검증 큐의 메시지({@link R2ObjectUploadEvent}) key로 R2에서 파일을 내려받아 {@link S3UploadVerificationService}로 검증한다.
 *
 * <p>inbox 처리권을 잡지 않는다 — 같은 key를 다시 검증해도 같은 결과를 같은 값으로 쓰므로 중복 전달이 결과를 바꾸지 않고,
 * 그 대가는 파일을 한 번 더 내려받는 것뿐이다.</p>
 *
 * <p>이미지가 아닌 파일은 서비스가 실패로 기록하고 정상 확인(ack)한다. 다운로드·DB 쓰기 같은 일시 오류는 예외로 올려
 * 컨테이너가 재시도한다. 해석할 수 없는 메시지는 다시 받아도 같으므로 {@link AmqpRejectAndDontRequeueException}으로
 * 재시도 없이 버린다.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class R2UploadVerificationListener implements MessageListener {

    private final ObjectMapper objectMapper;
    private final S3Client s3Client;
    private final S3UploadVerificationService s3UploadVerificationService;

    @Value("${spring.cloud.aws.s3.bucket}")
    private String bucket;

    @Override
    public void onMessage(Message message) {
        String key = readKey(message);
        try (ResponseInputStream<GetObjectResponse> object = s3Client.getObject(req -> req.bucket(bucket).key(key))) {
            s3UploadVerificationService.verify(key, object);
        } catch (NoSuchKeyException e) {
            // 웹훅 뒤 이미 지워진 오브젝트 — 다시 받아도 없으므로 재시도하지 않는다.
            log.warn("업로드 검증 대상 오브젝트 없음 - key={}", key);
        } catch (IOException e) {
            throw new UncheckedIOException("R2 오브젝트 스트림 닫기 실패 - key=" + key, e);
        }
    }

    private String readKey(Message message) {
        R2ObjectUploadEvent event;
        try {
            event = objectMapper.readValue(message.getBody(), R2ObjectUploadEvent.class);
        } catch (IOException e) {
            throw new AmqpRejectAndDontRequeueException("업로드 검증 메시지 해석 실패", e);
        }
        if (event == null || event.key() == null || event.key().isBlank()) {
            throw new AmqpRejectAndDontRequeueException("업로드 검증 메시지에 key 없음");
        }
        return event.key();
    }
}

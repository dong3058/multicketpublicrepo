package com.yeogong.demo.s3file;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.s3file.listener.R2UploadVerificationListener;
import com.yeogong.demo.s3file.service.S3UploadVerificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 업로드 검증 큐 소비자. 스토리지 클라이언트(S3Client)는 외부 R2 연결이라 mock으로 두고, 메시지 해석·다운로드 요청 구성·
 * 예외 분류(재시도 없이 버림 / 건너뜀 / 재시도 대상)만 본다. 큐 배선 자체는 {@code R2UploadVerificationQueueIntegrationTest}가 본다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("R2UploadVerificationListener — 업로드 검증 큐 메시지로 R2 파일을 내려받아 검증")
class R2UploadVerificationListenerTest {

    private static final String BUCKET = "test-bucket";
    private static final String KEY = "img/performance_poster/uuid.png";

    @Mock private S3Client s3Client;
    @Mock private S3UploadVerificationService s3UploadVerificationService;

    private R2UploadVerificationListener listener;

    @BeforeEach
    void setUp() {
        listener = new R2UploadVerificationListener(new ObjectMapper(), s3Client, s3UploadVerificationService);
        ReflectionTestUtils.setField(listener, "bucket", BUCKET);
    }

    private static Message message(String json) {
        return new Message(json.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }

    private static ResponseInputStream<GetObjectResponse> objectStream(byte[] bytes, AtomicBoolean closed) {
        InputStream source = new ByteArrayInputStream(bytes) {
            @Override
            public void close() {
                closed.set(true);
            }
        };
        return new ResponseInputStream<>(GetObjectResponse.builder().build(), AbortableInputStream.create(source));
    }

    @SuppressWarnings("unchecked")
    private static Consumer<GetObjectRequest.Builder> anyRequestConsumer() {
        return any(Consumer.class);
    }

    @Test
    @DisplayName("메시지 key로 설정된 버킷의 오브젝트를 내려받아 검증 서비스에 넘기고, 다 쓴 스트림은 닫는다")
    void downloadsObjectAndVerifies() {
        AtomicBoolean closed = new AtomicBoolean(false);
        ResponseInputStream<GetObjectResponse> stream = objectStream(new byte[]{1, 2, 3}, closed);
        when(s3Client.getObject(anyRequestConsumer())).thenReturn(stream);

        listener.onMessage(message("{\"key\":\"" + KEY + "\",\"eventId\":\"evt-1\"}"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<GetObjectRequest.Builder>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(s3Client).getObject(captor.capture());
        GetObjectRequest.Builder builder = GetObjectRequest.builder();
        captor.getValue().accept(builder);
        GetObjectRequest request = builder.build();
        assertThat(request.bucket()).isEqualTo(BUCKET);
        assertThat(request.key()).isEqualTo(KEY);

        verify(s3UploadVerificationService).verify(eq(KEY), eq(stream));
        assertThat(closed).isTrue();
    }

    @Test
    @DisplayName("오브젝트가 이미 지워졌으면(NoSuchKey) 예외 없이 건너뛰고 검증 서비스를 부르지 않는다")
    void missingObject_skipped() {
        when(s3Client.getObject(anyRequestConsumer()))
                .thenThrow(NoSuchKeyException.builder().message("no such key").build());

        listener.onMessage(message("{\"key\":\"" + KEY + "\",\"eventId\":\"evt-1\"}"));

        verifyNoInteractions(s3UploadVerificationService);
    }

    @Test
    @DisplayName("JSON으로 해석할 수 없는 메시지는 재시도 없이 버리도록 AmqpRejectAndDontRequeueException을 던진다")
    void malformedMessage_rejectedWithoutRequeue() {
        assertThatThrownBy(() -> listener.onMessage(message("not-a-json")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);

        verifyNoInteractions(s3Client, s3UploadVerificationService);
    }

    @Test
    @DisplayName("key가 없거나 비어 있는 메시지도 재시도 없이 버린다")
    void blankKey_rejectedWithoutRequeue() {
        assertThatThrownBy(() -> listener.onMessage(message("{\"key\":\" \",\"eventId\":\"evt-1\"}")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThatThrownBy(() -> listener.onMessage(message("{\"eventId\":\"evt-1\"}")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);

        verifyNoInteractions(s3Client, s3UploadVerificationService);
    }

    @Test
    @DisplayName("검증 중 스토리지 읽기가 끊기면(UncheckedIOException) 그대로 올려 컨테이너가 재시도하게 한다")
    void readFailure_propagatesForRetry() {
        AtomicBoolean closed = new AtomicBoolean(false);
        ResponseInputStream<GetObjectResponse> stream = objectStream(new byte[]{1}, closed);
        when(s3Client.getObject(anyRequestConsumer())).thenReturn(stream);
        when(s3UploadVerificationService.verify(eq(KEY), any()))
                .thenThrow(new UncheckedIOException(new java.io.IOException("연결 끊김")));

        assertThatThrownBy(() -> listener.onMessage(message("{\"key\":\"" + KEY + "\",\"eventId\":\"evt-1\"}")))
                .isInstanceOf(UncheckedIOException.class)
                .isNotInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(closed).isTrue();
    }
}

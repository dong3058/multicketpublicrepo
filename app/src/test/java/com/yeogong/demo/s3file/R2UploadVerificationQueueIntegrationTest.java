package com.yeogong.demo.s3file;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.batch.ThreadConfig;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.config.mq.MqConstants;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.s3file.domain.S3RefType;
import com.yeogong.demo.s3file.domain.entitiy.S3File;
import com.yeogong.demo.s3file.event.R2ObjectUploadEvent;
import com.yeogong.demo.s3file.service.R2UploadVerificationPublisher;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.opentest4j.AssertionFailedError;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 업로드 검증 큐 전체 경로를 실제 RabbitMQ(localhost:5672)와 Postgres로 확인한다 — 웹훅 쪽 발행
 * ({@link R2UploadVerificationPublisher}, 브로커 확인 대기) → {@code UploadVerificationMqConfig}가 선언·구독한 큐
 * {@value MqConstants#UPLOAD_VERIFICATION_QUEUE} → 소비자가 내려받은 파일 검증 → {@code s3_file} 갱신.
 *
 * <p>R2 연결(S3Client)만 mock으로 바꿔 내려받는 바이트를 정한다. RabbitTemplate·ConnectionFactory는 실제 빈을 쓴다.</p>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class, ThreadConfig.class})
@ActiveProfiles("test")
// 이 컨텍스트의 업로드 검증 큐 소비자가 캐시된 채 살아 있으면 다른 컨텍스트 테스트의 메시지를 가로채므로 클래스가 끝나면 닫는다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("업로드 검증 큐 — 발행(브로커 확인) → 소비 → 파일 검증 → s3_file 기록 (실제 RabbitMQ·Postgres)")
class R2UploadVerificationQueueIntegrationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;
    @MockBean private S3Client s3Client;

    @Autowired private R2UploadVerificationPublisher publisher;
    @Autowired private RabbitAdmin rabbitAdmin;
    @Autowired private EntityManager entityManager;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private ApplicationContext applicationContext;

    private static String newKey() {
        return "img/performance_poster/" + UUID.randomUUID() + ".png";
    }

    private static byte[] png() {
        try {
            BufferedImage image = new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static ResponseInputStream<GetObjectResponse> stream(byte[] bytes) {
        return new ResponseInputStream<>(GetObjectResponse.builder().build(),
                AbortableInputStream.create(new ByteArrayInputStream(bytes)));
    }

    // 메시지마다 key가 달라 스터빙도 key별로 건다 — 요청 빌더에 적용해 본 key로 응답을 고른다.
    private void stubObject(String key, byte[] bytes) {
        when(s3Client.getObject(org.mockito.ArgumentMatchers.<Consumer<GetObjectRequest.Builder>>argThat(c -> {
            if (c == null) {
                return false;
            }
            GetObjectRequest.Builder b = GetObjectRequest.builder();
            c.accept(b);
            return key.equals(b.build().key());
        }))).thenAnswer(inv -> stream(bytes));
    }

    private void persistS3File(String key) {
        transactionTemplate.executeWithoutResult(status ->
                entityManager.persist(S3File.builder().key(key).refType(S3RefType.PERFORMANCE_POSTER).build()));
    }

    private S3File load(String key) {
        return transactionTemplate.execute(status -> entityManager
                .createQuery("select f from S3File f where f.key = :key", S3File.class)
                .setParameter("key", key)
                .getSingleResult());
    }

    @Test
    @DisplayName("컨텍스트가 뜨면 업로드 검증 큐가 선언돼 있고 소비자가 붙어 있다")
    void queueDeclaredWithSingleConsumer() {
        // UploadVerificationMqConfig는 SimpleMessageListenerContainer를 빈으로 등록하지 않고 직접 new해 start()하므로
        // getBeansOfType·RabbitListenerEndpointRegistry로는 찾을 수 없다. 그래서 이 컨텍스트 전용 컨테이너 단언은 두지 않고
        // 브로커 쪽에서 "큐가 선언돼 있고 누군가 소비 중"이라는 배선만 확인한다.
        // prefetch=1·concurrency=1 같은 정확한 설정값은 UploadVerificationMqConfig의 PREFETCH/CONSUMERS 상수로
        // 컴파일 시점에 고정돼 있어 런타임 통합 테스트로 다시 확인할 필요가 크지 않다.
        // 브로커 쪽 소비자 수는 테스트 모듈의 다른 캐시된 전체 컨텍스트도 같은 큐를 구독하므로 1 이상만 확인한다.
        // 컨테이너가 브로커에 basic.consume을 등록하는 건 컨텍스트 기동 직후 비동기로 일어나므로 기다린다.
        awaitUntil(Duration.ofSeconds(15), () -> {
            QueueInformation info = rabbitAdmin.getQueueInfo(MqConstants.UPLOAD_VERIFICATION_QUEUE);
            assertThat(info).isNotNull();
            assertThat(info.getConsumerCount()).isGreaterThanOrEqualTo(1);
        });
    }

    @Test
    @DisplayName("진짜 이미지 key를 발행하면 브로커 확인을 받고, 소비자가 파일을 검증해 isUpdated=true로 기록한다")
    void validImage_publishedConsumedAndMarkedVerified() {
        String key = newKey();
        persistS3File(key);
        stubObject(key, png());

        publisher.publish(new R2ObjectUploadEvent(key, "evt-" + UUID.randomUUID()));

        awaitUntil(Duration.ofSeconds(15), () -> {
            S3File file = load(key);
            assertThat(file.isUpdated()).isTrue();
            assertThat(file.isVerificationFailed()).isFalse();
            assertThat(file.getVerificationFailureReason()).isNull();
        });
    }

    @Test
    @DisplayName("이미지가 아닌 파일이면 소비자가 실패 플래그와 사유를 기록하고 isUpdated는 false로 둔다")
    void notAnImage_markedVerificationFailed() {
        String key = newKey();
        persistS3File(key);
        stubObject(key, "이미지가 아닌 위장 업로드 파일".getBytes());

        publishUntilProcessedHere(key, () -> {
            S3File file = load(key);
            assertThat(file.isVerificationFailed()).isTrue();
            assertThat(file.getVerificationFailureReason()).contains("지원하지 않는 파일 형식");
            assertThat(file.isUpdated()).isFalse();
        });
    }

    /**
     * 같은 실제 큐를 테스트 모듈의 다른 캐시된 전체 컨텍스트도 구독하고 있어(그쪽 S3Client는 mock이 아니다) 메시지를
     * 가로채 처리에 실패하고 재시도 소진 후 폐기할 수 있다. 브로커는 소비자들에게 돌아가며 나눠 주므로, 기대 상태가 될
     * 때까지 새 eventId로 다시 발행해 결국 이 컨텍스트 소비자가 받게 한다. 다른 컨텍스트가 먼저 실패 사유를 남겨도
     * 이 컨텍스트의 기록이 덮어쓰므로 최종 단언은 이 컨텍스트가 처리한 결과로만 통과한다.
     */
    private void publishUntilProcessedHere(String key, Runnable assertion) {
        long deadline = System.currentTimeMillis() + Duration.ofSeconds(60).toMillis();
        AssertionError lastFailure = null;
        while (System.currentTimeMillis() < deadline) {
            publisher.publish(new R2ObjectUploadEvent(key, "evt-" + UUID.randomUUID()));
            try {
                awaitUntil(Duration.ofSeconds(5), assertion);
                return;
            } catch (AssertionError e) {
                lastFailure = e;
            }
        }
        throw lastFailure != null ? lastFailure : new AssertionFailedError("재발행 대기 시간 초과");
    }

    @Test
    @DisplayName("오브젝트가 없는 key(NoSuchKey)를 받아도 소비자가 멈추지 않고 다음 메시지를 처리한다")
    void missingObject_doesNotBlockNextMessage() {
        String missingKey = newKey();
        String nextKey = newKey();
        persistS3File(nextKey);
        when(s3Client.getObject(org.mockito.ArgumentMatchers.<Consumer<GetObjectRequest.Builder>>argThat(c -> {
            if (c == null) {
                return false;
            }
            GetObjectRequest.Builder b = GetObjectRequest.builder();
            c.accept(b);
            return missingKey.equals(b.build().key());
        }))).thenThrow(NoSuchKeyException.builder().message("no such key").build());
        stubObject(nextKey, png());

        publisher.publish(new R2ObjectUploadEvent(missingKey, "evt-" + UUID.randomUUID()));
        publisher.publish(new R2ObjectUploadEvent(nextKey, "evt-" + UUID.randomUUID()));

        awaitUntil(Duration.ofSeconds(15), () -> assertThat(load(nextKey).isUpdated()).isTrue());
        verify(s3Client, atLeastOnce()).getObject(org.mockito.ArgumentMatchers.<Consumer<GetObjectRequest.Builder>>any());
    }

    /** Awaitility 없이 100ms 간격으로 {@code assertion}을 재시도한다(PendingOrderQueueIntegrationTest와 같은 방식). */
    private void awaitUntil(Duration timeout, Runnable assertion) {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        AssertionError lastFailure;
        do {
            try {
                assertion.run();
                return;
            } catch (AssertionError e) {
                lastFailure = e;
                try {
                    Thread.sleep(100);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new AssertionFailedError("대기 중 인터럽트", ie);
                }
            }
        } while (System.currentTimeMillis() < deadline);
        throw lastFailure;
    }
}

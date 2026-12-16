package com.yeogong.demo.userlog.service;

import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.port.UserLogBuffer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * {@link UserLogFlushService} — Redis 버퍼를 비워 outbox에 {@code USER_LOG_BATCH}로 묶어 적재하는지,
 * 실패하면 꺼낸 로그를 버퍼에 되돌리는지 검증한다. 버퍼·outbox·트랜잭션 매니저는 mock이다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("UserLogFlushService")
class UserLogFlushServiceTest {

    @Mock private UserLogBuffer userLogBuffer;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private PlatformTransactionManager transactionManager;

    private UserLogFlushService service;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new UserLogFlushService(userLogBuffer, outboxEventPublisher, transactionManager);
    }

    @Test
    @DisplayName("버퍼가 비어 있으면 outbox에 아무것도 적재하지 않는다")
    void emptyBuffer_publishesNothing() {
        when(userLogBuffer.drainAll()).thenReturn(List.of());

        assertThat(service.flush()).isZero();

        verifyNoInteractions(outboxEventPublisher, transactionManager);
    }

    @Test
    @DisplayName("500건씩 묶어 USER_LOG_BATCH로 적재한다 — 1,201건이면 이벤트 3개(500·500·201)를 한 트랜잭션으로")
    @SuppressWarnings("unchecked")
    void publishesInChunksWithinOneTransaction() {
        List<UserLog> logs = IntStream.range(0, 1201).mapToObj(i -> UserLog.builder().refId((long) i).build()).toList();
        when(userLogBuffer.drainAll()).thenReturn(logs);

        assertThat(service.flush()).isEqualTo(1201);

        ArgumentCaptor<Object> payloads = ArgumentCaptor.forClass(Object.class);
        verify(outboxEventPublisher, times(3)).publish(eq(OutboxEventType.USER_LOG_BATCH), payloads.capture());
        assertThat(payloads.getAllValues()).extracting(p -> ((List<UserLog>) p).size()).containsExactly(500, 500, 201);
        verify(transactionManager, times(1)).getTransaction(any());
        verify(transactionManager).commit(any());
        verify(userLogBuffer, never()).restore(any());
    }

    @Test
    @DisplayName("outbox 적재가 실패하면 꺼낸 로그를 버퍼에 되돌리고 예외를 다시 던진다")
    void publishFailure_restoresToBuffer() {
        List<UserLog> logs = List.of(UserLog.builder().refId(1L).build(), UserLog.builder().refId(2L).build());
        when(userLogBuffer.drainAll()).thenReturn(logs);
        doThrow(new IllegalStateException("DB 오류")).when(outboxEventPublisher).publish(any(), any());

        assertThatThrownBy(() -> service.flush()).isInstanceOf(IllegalStateException.class);

        verify(userLogBuffer).restore(logs);
        verify(transactionManager).rollback(any());
    }
}

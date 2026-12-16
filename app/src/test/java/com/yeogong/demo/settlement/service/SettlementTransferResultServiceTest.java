package com.yeogong.demo.settlement.service;

import com.yeogong.demo.event.event.SettlementTransferEvent;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.port.OutboxPort;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementDateCalculator;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.PayoutRequest;
import com.yeogong.demo.settlement.exception.SettlementValidationException;
import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.settlement.support.SettlementFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementTransferResultService — 조건부 UPDATE로 상태를 바꾸는 짧은 트랜잭션 구간")
class SettlementTransferResultServiceTest {

    @Mock
    private SettlementPort settlementPort;
    @Mock
    private SettlementDateCalculator settlementDateCalculator;
    @Mock
    private OutboxEventPublisher outboxEventPublisher;
    @Mock
    private OutboxPort outboxPort;

    @InjectMocks
    private SettlementTransferResultService service;

    private static final LocalDate SETTLEMENT_DATE = LocalDate.of(2026, 2, 27);
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 1);
    private static final LocalDate PAY_DATE = LocalDate.of(2026, 3, 2);
    private static final String REQUEST_ID = "settlement-transfer-42";

    private Settlement stubSettlement(SettlementStatus status, int attempt, String transferId, LocalDate payDate) {
        Settlement settlement = SettlementFixture.settlement(42L, 10_000L, SETTLEMENT_DATE);
        ReflectionTestUtils.setField(settlement, "status", status);
        ReflectionTestUtils.setField(settlement, "transferAttempt", attempt);
        ReflectionTestUtils.setField(settlement, "transferId", transferId);
        ReflectionTestUtils.setField(settlement, "payDate", payDate);
        when(settlementPort.findByIdForTransfer(42L)).thenReturn(Optional.of(settlement));
        return settlement;
    }

    // 시작 경로는 outbox 행을 먼저 만들어(prepare) 그 이벤트 id를 정산에 기록한 뒤 저장(publish)한다.
    private OutboxEvent stubPrepare() {
        OutboxEvent prepared = OutboxEvent.builder().eventId(UUID.randomUUID())
                .eventType(OutboxEventType.SETTLEMENT_TRANSFER).payload("{}").build();
        when(outboxEventPublisher.prepare(eq(OutboxEventType.SETTLEMENT_TRANSFER), any())).thenReturn(prepared);
        return prepared;
    }

    @Nested
    @DisplayName("startTransfer — 관리자 지급요청")
    class StartTransfer {

        @Test
        @DisplayName("현재 차수 조건으로 PROCESSING UPDATE가 성공하면, 저장한 것과 같은 이니시스 형식 X-Request-ID로 outbox를 적재한다")
        void updated_publishesOutbox() {
            stubSettlement(SettlementStatus.PENDING, 1, null, null);
            when(settlementDateCalculator.resolvePayDate(SETTLEMENT_DATE, TODAY)).thenReturn(PAY_DATE);
            OutboxEvent prepared = stubPrepare();
            when(settlementPort.startTransfer(eq(42L), eq(SettlementStatus.PENDING), eq(1), eq(1), anyString(),
                    eq(prepared.getEventId()), eq(PAY_DATE))).thenReturn(1);

            service.startTransfer(42L, TODAY);

            ArgumentCaptor<String> savedRequestId = ArgumentCaptor.forClass(String.class);
            verify(settlementPort).startTransfer(eq(42L), eq(SettlementStatus.PENDING), eq(1), eq(1),
                    savedRequestId.capture(), eq(prepared.getEventId()), eq(PAY_DATE));
            assertThat(savedRequestId.getValue())
                    .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}-[0-9]{17}");
            verify(outboxEventPublisher).prepare(OutboxEventType.SETTLEMENT_TRANSFER,
                    new SettlementTransferEvent(42L, savedRequestId.getValue()));
            verify(outboxEventPublisher).publish(prepared);
        }

        @Test
        @DisplayName("UPDATE가 0건이면(동시 요청에서 짐) 400, outbox를 적재하지 않는다")
        void lostRace_rejectedWithoutOutbox() {
            stubSettlement(SettlementStatus.PENDING, 0, null, null);
            when(settlementDateCalculator.resolvePayDate(any(), any())).thenReturn(PAY_DATE);
            OutboxEvent prepared = stubPrepare();
            when(settlementPort.startTransfer(anyLong(), any(), anyInt(), anyInt(), anyString(), any(), any())).thenReturn(0);

            assertThatThrownBy(() -> service.startTransfer(42L, TODAY)).isInstanceOf(SettlementValidationException.class);
            verify(outboxEventPublisher, never()).publish(prepared);
        }

        @Test
        @DisplayName("이미 PENDING이 아니면 UPDATE 전에 상태별 문구로 거절한다")
        void notPending_rejectedBeforeUpdate() {
            stubSettlement(SettlementStatus.REQUESTED, 0, REQUEST_ID, PAY_DATE);

            assertThatThrownBy(() -> service.startTransfer(42L, TODAY))
                    .isInstanceOf(SettlementValidationException.class)
                    .hasMessageContaining("이미 이니시스에 지급요청이 접수된");
            verify(settlementPort, never()).startTransfer(anyLong(), any(), anyInt(), anyInt(), anyString(), any(), any());
            verifyNoInteractions(outboxEventPublisher);
        }

        private static long anyLong() {
            return org.mockito.ArgumentMatchers.anyLong();
        }
    }

    @Test
    @DisplayName("loadPayoutRequest — 이 X-Request-ID로 PROCESSING일 때만 지급요청 값을 돌려준다")
    void loadPayoutRequest() {
        stubSettlement(SettlementStatus.PROCESSING, 0, REQUEST_ID, PAY_DATE);

        assertThat(service.loadPayoutRequest(42L, REQUEST_ID))
                .contains(new PayoutRequest(REQUEST_ID, "7", PAY_DATE, 10_000L));
        assertThat(service.loadPayoutRequest(42L, "settlement-transfer-42-1")).isEmpty();
    }

    @Test
    @DisplayName("상태 반영 메서드는 바뀐 row 수로 성공 여부를 돌려준다")
    void transitionsReturnWhetherChanged() {
        when(settlementPort.markRequested(42L, REQUEST_ID)).thenReturn(1);
        when(settlementPort.markTransferFailed(eq(42L), eq(REQUEST_ID), anyString())).thenReturn(0);

        assertThat(service.markRequested(42L, REQUEST_ID)).isTrue();
        assertThat(service.markTransferFailed(42L, REQUEST_ID, "x")).isFalse();
    }

    @Test
    @DisplayName("markTransferFailed — 사유를 500자로 잘라 넘긴다")
    void markTransferFailedTruncatesReason() {
        when(settlementPort.markTransferFailed(eq(42L), eq(REQUEST_ID), anyString())).thenReturn(1);

        assertThat(service.markTransferFailed(42L, REQUEST_ID, "x".repeat(800))).isTrue();
        verify(settlementPort).markTransferFailed(eq(42L), eq(REQUEST_ID), argThat(reason -> reason.length() == 500));
    }

    @Test
    @DisplayName("없는 정산이면 ResourceNotFoundException")
    void notFound() {
        when(settlementPort.findByIdForTransfer(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadPayoutRequest(1L, "x")).isInstanceOf(ResourceNotFoundException.class);
    }
}

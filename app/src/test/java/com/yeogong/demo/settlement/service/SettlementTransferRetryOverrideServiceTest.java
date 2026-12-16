package com.yeogong.demo.settlement.service;

import com.yeogong.demo.event.event.SettlementTransferEvent;
import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.port.OutboxPort;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementDateCalculator;
import com.yeogong.demo.settlement.SettlementStatus;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link SettlementTransferResultService}의 관리자 재시도·결과 정정 — 조건부 UPDATE 위임과 같은 시도의 inbox 동기화.
 * UPDATE 조건 자체는 {@code SettlementTransferOverrideUpdateTest}(실제 DB)가 본다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementTransferResultService — 관리자 재시도·결과 정정")
class SettlementTransferRetryOverrideServiceTest {

    @Mock private SettlementPort settlementPort;
    @Mock private SettlementDateCalculator settlementDateCalculator;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private OutboxPort outboxPort;

    @InjectMocks
    private SettlementTransferResultService service;

    private static final LocalDate SETTLEMENT_DATE = LocalDate.of(2026, 2, 27);
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 1);
    private static final LocalDate PAY_DATE = LocalDate.of(2026, 3, 2);
    private static final String OLD_REQUEST_ID = "old-request-id";

    private Settlement stub(SettlementStatus status, int attempt, UUID transferEventId) {
        Settlement settlement = SettlementFixture.settlement(42L, 10_000L, SETTLEMENT_DATE);
        ReflectionTestUtils.setField(settlement, "status", status);
        ReflectionTestUtils.setField(settlement, "transferAttempt", attempt);
        ReflectionTestUtils.setField(settlement, "transferId", OLD_REQUEST_ID);
        ReflectionTestUtils.setField(settlement, "transferEventId", transferEventId);
        when(settlementPort.findByIdForTransfer(42L)).thenReturn(Optional.of(settlement));
        return settlement;
    }

    @Nested
    @DisplayName("retryTransfer")
    class Retry {

        @Test
        @DisplayName("FAILED면 차수+1·새 X-Request-ID·새 outbox 이벤트 id로 PROCESSING UPDATE 후 outbox를 적재한다")
        void failed_startsNewAttempt() {
            stub(SettlementStatus.FAILED, 1, UUID.randomUUID());
            when(settlementDateCalculator.resolvePayDate(SETTLEMENT_DATE, TODAY)).thenReturn(PAY_DATE);
            OutboxEvent prepared = OutboxEvent.builder().eventId(UUID.randomUUID())
                    .eventType(OutboxEventType.SETTLEMENT_TRANSFER).payload("{}").build();
            when(outboxEventPublisher.prepare(eq(OutboxEventType.SETTLEMENT_TRANSFER), any())).thenReturn(prepared);
            when(settlementPort.startTransfer(eq(42L), eq(SettlementStatus.FAILED), eq(1), eq(2), anyString(),
                    eq(prepared.getEventId()), eq(PAY_DATE))).thenReturn(1);

            service.retryTransfer(42L, TODAY);

            ArgumentCaptor<String> requestId = ArgumentCaptor.forClass(String.class);
            verify(settlementPort).startTransfer(eq(42L), eq(SettlementStatus.FAILED), eq(1), eq(2),
                    requestId.capture(), eq(prepared.getEventId()), eq(PAY_DATE));
            assertThat(requestId.getValue()).isNotEqualTo(OLD_REQUEST_ID);
            verify(outboxEventPublisher).prepare(OutboxEventType.SETTLEMENT_TRANSFER,
                    new SettlementTransferEvent(42L, requestId.getValue()));
            verify(outboxEventPublisher).publish(prepared);
        }

        @Test
        @DisplayName("FAILED가 아니면 UPDATE·outbox 없이 거절한다")
        void notFailed_rejected() {
            stub(SettlementStatus.REQUESTED, 0, null);

            assertThatThrownBy(() -> service.retryTransfer(42L, TODAY)).isInstanceOf(SettlementValidationException.class);
            verify(settlementPort, never()).startTransfer(anyLong(), any(), anyInt(), anyInt(), anyString(), any(), any());
            verifyNoInteractions(outboxEventPublisher);
        }
    }

    @Nested
    @DisplayName("overrideTransferResult")
    class Override {

        @Test
        @DisplayName("FAILED → REQUESTED 정정 시 조회 시점 상태 조건으로 UPDATE하고, 같은 시도의 inbox를 DONE으로 맞춘다(사유 표시 포함)")
        void failedToRequested_syncsInboxDone() {
            UUID eventId = UUID.randomUUID();
            stub(SettlementStatus.FAILED, 0, eventId);
            when(settlementPort.overrideTransferResult(eq(42L), eq(SettlementStatus.FAILED), eq(SettlementStatus.REQUESTED),
                    anyString())).thenReturn(1);
            when(outboxPort.overrideInboxStatus(eq(eventId), eq(InboxEventStatus.DONE), anyString())).thenReturn(1);

            service.overrideTransferResult(42L, SettlementStatus.REQUESTED, "이니시스 지급 확인");

            String memo = "[관리자 정정 → REQUESTED] 이니시스 지급 확인";
            verify(settlementPort).overrideTransferResult(42L, SettlementStatus.FAILED, SettlementStatus.REQUESTED, memo);
            verify(outboxPort).overrideInboxStatus(eventId, InboxEventStatus.DONE, memo);
        }

        @Test
        @DisplayName("REQUESTED → FAILED 정정은 inbox를 FAILED로 맞춘다")
        void requestedToFailed_syncsInboxFailed() {
            UUID eventId = UUID.randomUUID();
            stub(SettlementStatus.REQUESTED, 0, eventId);
            when(settlementPort.overrideTransferResult(eq(42L), eq(SettlementStatus.REQUESTED), eq(SettlementStatus.FAILED),
                    anyString())).thenReturn(1);

            service.overrideTransferResult(42L, SettlementStatus.FAILED, "미지급 확인");

            verify(outboxPort).overrideInboxStatus(eq(eventId), eq(InboxEventStatus.FAILED), anyString());
        }

        @Test
        @DisplayName("지급요청 이벤트 id가 없는 옛 정산이면 정산만 바꾸고 inbox는 건드리지 않는다")
        void noEventId_settlementOnly() {
            stub(SettlementStatus.FAILED, 0, null);
            when(settlementPort.overrideTransferResult(anyLong(), any(), any(), anyString())).thenReturn(1);

            service.overrideTransferResult(42L, SettlementStatus.REQUESTED, "확인");

            verifyNoInteractions(outboxPort);
        }

        @Test
        @DisplayName("UPDATE가 0건이면(다른 요청이 먼저 바꿈) 400, inbox는 건드리지 않는다")
        void lostRace_rejected() {
            stub(SettlementStatus.FAILED, 0, UUID.randomUUID());
            when(settlementPort.overrideTransferResult(anyLong(), any(), any(), anyString())).thenReturn(0);

            assertThatThrownBy(() -> service.overrideTransferResult(42L, SettlementStatus.REQUESTED, "확인"))
                    .isInstanceOf(SettlementValidationException.class);
            verifyNoInteractions(outboxPort);
        }

        @Test
        @DisplayName("허용되지 않는 정정(PENDING 정산)은 UPDATE 전에 거절한다")
        void pending_rejectedBeforeUpdate() {
            stub(SettlementStatus.PENDING, 0, null);

            assertThatThrownBy(() -> service.overrideTransferResult(42L, SettlementStatus.REQUESTED, "확인"))
                    .isInstanceOf(SettlementValidationException.class);
            verify(settlementPort, never()).overrideTransferResult(anyLong(), any(), any(), any());
        }
    }
}

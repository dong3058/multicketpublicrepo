package com.yeogong.demo.settlement.service;

import com.yeogong.demo.payment.exception.PlatformTransferException;
import com.yeogong.demo.settlement.dto.PayoutOutcome;
import com.yeogong.demo.settlement.dto.PayoutRequest;
import com.yeogong.demo.settlement.exception.SettlementTransferRejectedException;
import com.yeogong.demo.settlement.port.PlatformTransferClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link SettlementTransferService} — 관리자 지급요청 위임과, outbox 소비 시 이니시스 응답별 상태 분기를 검증한다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementTransferService — 관리자 지급요청 / 메시지 소비")
class SettlementTransferServiceTest {

    @Mock
    private PlatformTransferClient platformTransferClient;
    @Mock
    private SettlementTransferResultService resultService;

    private SettlementTransferService service;

    private static final Long ID = 42L;
    private static final String REQUEST_ID = "settlement-transfer-42";
    private static final LocalDate PAY_DATE = LocalDate.of(2026, 3, 2);
    private static final PayoutRequest REQUEST = new PayoutRequest(REQUEST_ID, "7", PAY_DATE, 10_000L);

    @BeforeEach
    void setUp() {
        service = new SettlementTransferService(platformTransferClient, resultService);
    }

    @Test
    @DisplayName("requestTransfer — PROCESSING 전이 + outbox 적재를 위임하고, 이니시스는 부르지 않는다")
    void requestTransfer_delegatesWithoutCallingPg() {
        service.requestTransfer(ID);

        verify(resultService).startTransfer(eq(ID), any(LocalDate.class));
        verifyNoInteractions(platformTransferClient);
    }

    @Nested
    @DisplayName("processTransfer — outbox 메시지 소비")
    class ProcessTransfer {

        @Test
        @DisplayName("정산이 이 X-Request-ID로 PROCESSING이 아니면(재전달·이전 차수) 이니시스를 부르지 않는다")
        void notProcessing_skipped() {
            when(resultService.loadPayoutRequest(ID, REQUEST_ID)).thenReturn(Optional.empty());

            service.processTransfer(ID, REQUEST_ID);

            verifyNoInteractions(platformTransferClient);
        }

        @Test
        @DisplayName("접수(SB01) → REQUESTED")
        void accepted_requested() {
            when(resultService.loadPayoutRequest(ID, REQUEST_ID)).thenReturn(Optional.of(REQUEST));
            when(platformTransferClient.requestPayout(REQUEST)).thenReturn(PayoutOutcome.accepted("SB01"));

            service.processTransfer(ID, REQUEST_ID);

            verify(resultService).markRequested(ID, REQUEST_ID);
        }

        @Test
        @DisplayName("거절 → 상태를 바꾸지 않고 예외를 던져 DLQ(→ FAILED)에 맡긴다")
        void rejected_throwsForDeadLetter() {
            when(resultService.loadPayoutRequest(ID, REQUEST_ID)).thenReturn(Optional.of(REQUEST));
            when(platformTransferClient.requestPayout(REQUEST)).thenReturn(PayoutOutcome.rejected("EH99", "계좌 오류"));

            assertThatThrownBy(() -> service.processTransfer(ID, REQUEST_ID))
                    .isInstanceOf(SettlementTransferRejectedException.class);
            verify(resultService, never()).markRequested(eq(ID), anyString());
        }

        @Test
        @DisplayName("통신 오류 → 상태를 바꾸지 않고(PROCESSING 유지) 예외를 던져 DLQ(→ FAILED)에 맡긴다")
        void communicationError_rethrowKeepingProcessing() {
            when(resultService.loadPayoutRequest(ID, REQUEST_ID)).thenReturn(Optional.of(REQUEST));
            PlatformTransferException failure = new PlatformTransferException("타임아웃", null);
            when(platformTransferClient.requestPayout(REQUEST)).thenThrow(failure);

            assertThatThrownBy(() -> service.processTransfer(ID, REQUEST_ID)).isSameAs(failure);
            verify(resultService, never()).markRequested(eq(ID), anyString());
            verify(resultService, never()).markTransferFailed(eq(ID), anyString(), anyString());
        }

        @Test
        @DisplayName("중복 접수(EH06) → 같은 X-Request-ID가 이미 접수된 것이라 REQUESTED")
        void duplicate_requested() {
            when(resultService.loadPayoutRequest(ID, REQUEST_ID)).thenReturn(Optional.of(REQUEST));
            when(platformTransferClient.requestPayout(REQUEST)).thenReturn(PayoutOutcome.duplicate("EH06"));

            service.processTransfer(ID, REQUEST_ID);

            verify(resultService).markRequested(ID, REQUEST_ID);
        }
    }
}

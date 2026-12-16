package com.yeogong.demo.payment.pending;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.PaymentAlreadyCancelledException;
import com.yeogong.demo.payment.exception.PaymentClientException;
import com.yeogong.demo.payment.exception.PaymentNotPaidException;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.payment.exception.PgProviderFailureException;
import com.yeogong.demo.payment.dto.PaymentCancelResult;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.payment.service.OrderStatusLock;
import com.yeogong.demo.payment.service.PaymentTransactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * PendingOrderCancellationService의 락 선점 + cancelPaymentByAdmin() 예외별 boolean 분기 검증.
 *
 * <p>true/false는 doProcess()가 "PortOne 취소 뒤 FAIL 확정인지, 취소 없이 FAIL 확정인지"를 가르는 신호라 각
 * PortOne 예외 유형이 올바른 쪽으로 매핑되는지가 핵심이다. 이 서비스는 Redis(Redisson) delayed
 * queue 컨슈머(메인 경로)와 {@code PendingOrderItemProcessor}(안전망 배치) 양쪽이 공유 호출하므로,
 * 여기서 검증된 분기는 두 경로 모두에 그대로 적용된다.</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PendingOrderCancellationServiceTest {

    @Mock private PaymentGateway paymentClientService;
    @Mock private PaymentTransactionService paymentTransactionService;
    @Mock private OrderPort orderPort;

    private PendingOrderCancellationService service;

    private static final Long ORDER_ID = 1L;
    private static final String PAYMENT_ID = "payment-1";

    private OrderStatusLock orderStatusLock;

    @BeforeEach
    void setUp() {
        orderStatusLock = new OrderStatusLock();
        service = new PendingOrderCancellationService(
                paymentClientService, paymentTransactionService, orderStatusLock, orderPort);

        when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.PENDING);
        when(orderPort.findPaymentKeyByOrderId(ORDER_ID)).thenReturn(Optional.of(PAYMENT_ID));
    }

    @Test
    @DisplayName("락 선점 실패 — 다른 경로가 같은 주문 락을 잡고 있으면 기다리지 않고 PortOne/DB를 건드리지 않은 채 스킵한다")
    void lockNotAcquired_skipsWithoutTouchingPortOneOrDb() throws InterruptedException {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> orderStatusLock.runWithLock(ORDER_ID, () -> {
            held.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        holder.start();
        assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();

        try {
            Optional<Long> result = service.tryExpirePendingOrder(ORDER_ID);

            assertThat(result).isEmpty();
            verifyNoInteractions(paymentClientService);
            verify(paymentTransactionService, never()).getOrderStatus(any());
            verify(paymentTransactionService, never()).batchFailIfPending(any());
        } finally {
            release.countDown();
            holder.join();
        }
    }

    @Test
    @DisplayName("PortOne 취소 정상 처리 → 관리자 취소는 웹훅이 없으므로 취소 뒤 그 자리에서 batchFailIfPending으로 직접 FAIL 확정, orderId 반환")
    void cancelSucceeds_finalizesDirectlyAfterCancel() {
        when(paymentTransactionService.batchFailIfPending(ORDER_ID))
                .thenReturn(Optional.of(mock(PaymentCancelResult.class)));

        Optional<Long> result = service.tryExpirePendingOrder(ORDER_ID);

        assertThat(result).contains(ORDER_ID);
        InOrder inOrder = inOrder(paymentClientService, paymentTransactionService);
        inOrder.verify(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());
        inOrder.verify(paymentTransactionService).batchFailIfPending(ORDER_ID);
    }

    @Test
    @DisplayName("PortOne 취소 정상 처리 후 batchFailIfPending이 비어 있음(그 사이 다른 경로가 확정) → Optional.empty")
    void cancelSucceeds_butAlreadyFinalized_returnsEmpty() {
        when(paymentTransactionService.batchFailIfPending(ORDER_ID)).thenReturn(Optional.empty());

        Optional<Long> result = service.tryExpirePendingOrder(ORDER_ID);

        assertThat(result).isEmpty();
        verify(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());
        verify(paymentTransactionService).batchFailIfPending(ORDER_ID);
    }

    @Test
    @DisplayName("PortOne에 결제 기록 자체가 없음 → 직접 FAIL 확정")
    void noPaymentRecord_finalizesDirectly() {
        doThrow(new PaymentRecordNotFoundException("결제건 없음", new RuntimeException())).when(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());
        when(paymentTransactionService.batchFailIfPending(ORDER_ID))
                .thenReturn(Optional.of(mock(PaymentCancelResult.class)));

        Optional<Long> result = service.tryExpirePendingOrder(ORDER_ID);

        assertThat(result).contains(ORDER_ID);
        verify(paymentTransactionService).batchFailIfPending(ORDER_ID);
    }

    @Test
    @DisplayName("PortOne 결제가 아직 승인 전(PaymentNotPaidException, READY 상태) → PaymentRecordNotFoundException과 동일하게 직접 FAIL 확정")
    void notPaidYet_finalizesDirectly() {
        doThrow(new PaymentNotPaidException("아직 승인되지 않은 결제입니다.", new RuntimeException())).when(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());
        when(paymentTransactionService.batchFailIfPending(ORDER_ID))
                .thenReturn(Optional.of(mock(PaymentCancelResult.class)));

        Optional<Long> result = service.tryExpirePendingOrder(ORDER_ID);

        assertThat(result).contains(ORDER_ID);
        verify(paymentTransactionService).batchFailIfPending(ORDER_ID);
    }

    @Test
    @DisplayName("이미 취소된 결제건(앞선 실행이 취소 후 확정 실패 등) → 취소 성공과 같이 직접 FAIL 확정, orderId 반환")
    void alreadyCancelled_finalizesDirectly() {
        doThrow(new PaymentAlreadyCancelledException("이미 취소된 결제건입니다.", new RuntimeException())).when(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());
        when(paymentTransactionService.batchFailIfPending(ORDER_ID))
                .thenReturn(Optional.of(mock(PaymentCancelResult.class)));

        Optional<Long> result = service.tryExpirePendingOrder(ORDER_ID);

        assertThat(result).contains(ORDER_ID);
        verify(paymentTransactionService).batchFailIfPending(ORDER_ID);
    }

    @Test
    @DisplayName("PG사 자체 오류 → true/false로 단정하지 않고 예외를 그대로 전파한다(호출부가 각자 흡수)")
    void pgProviderFailure_propagatesInsteadOfGuessing() {
        doThrow(new PgProviderFailureException("PG사 오류", new RuntimeException())).when(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());

        assertThatThrownBy(() -> service.tryExpirePendingOrder(ORDER_ID))
                .isInstanceOf(PgProviderFailureException.class);

        verify(paymentTransactionService, never()).batchFailIfPending(any());
    }

    @Test
    @DisplayName("그 외 PortOne 클라이언트 오류 → TicketException으로 변환되어 전파(수동 확인 필요)")
    void otherClientError_propagatesAsTicketException() {
        doThrow(new PaymentClientException("알 수 없는 오류", new RuntimeException())).when(paymentClientService).cancelPaymentByAdmin(eq(PAYMENT_ID), any());

        assertThatThrownBy(() -> service.tryExpirePendingOrder(ORDER_ID))
                .isInstanceOf(TicketException.class);

        verify(paymentTransactionService, never()).batchFailIfPending(any());
    }

    @Test
    @DisplayName("PENDING이 아니면 PortOne 호출 자체를 하지 않고 건너뛴다")
    void notPending_skipsWithoutCallingPortOne() {
        when(paymentTransactionService.getOrderStatus(ORDER_ID)).thenReturn(TicketOrderStatus.SUCCESS);

        Optional<Long> result = service.tryExpirePendingOrder(ORDER_ID);

        assertThat(result).isEmpty();
        verifyNoInteractions(paymentClientService);
    }
}

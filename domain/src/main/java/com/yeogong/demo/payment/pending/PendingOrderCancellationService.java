package com.yeogong.demo.payment.pending;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.PaymentAlreadyCancelledException;
import com.yeogong.demo.payment.exception.PaymentClientException;
import com.yeogong.demo.payment.exception.PaymentNotPaidException;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.payment.service.OrderStatusLock;
import com.yeogong.demo.payment.service.PaymentTransactionService;
import com.yeogong.demo.ticket.exception.TicketException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.yeogong.demo.payment.port.PaymentGateway;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * PENDING 주문 만료 처리(결제 실패 확정 + 재고 복원)의 실제 로직을 담당한다.
 *
 * <p>Redis(Redisson) delayed queue 컨슈머(메인 경로)와 Spring Batch
 * {@code PendingOrderItemProcessor}(안전망 경로) 양쪽이 이 서비스 하나를 공유 호출한다 — PENDING
 * 재확인, PortOne 예외별 분기(취소 성공/기록 없음/이미 취소됨/PG사 자체 오류) 같은 "혹시 모를 상황에
 * 대한 방어 로직"을 두 경로에 각각 구현하지 않고 한 곳에만 둔다.</p>
 *
 * <p>두 경로가 같은 orderId를 동시에 건드릴 수 있으므로, confirm/cancel/webhook이 쓰는 대기형 락과 달리
 * 여기서는 기다리지 않는 시도({@link OrderStatusLock#tryExecuteWithLock})로 선점한다.
 * 어느 한쪽이 먼저 잡으면 다른 쪽은 조용히 양보(skip)한다 — 결과적으로 처리되는 주문은 같고, 어느
 * 경로가 처리했는지만 달라진다. 락은 {@link OrderStatusLock}(orderId)으로
 * confirm/cancel/webhook과 같은 키를 쓴다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PendingOrderCancellationService {

    private final PaymentGateway paymentClientService;
    private final PaymentTransactionService paymentTransactionService;
    private final OrderStatusLock orderStatusLock;
    private final OrderPort orderPort;

    /**
     * @param orderId PENDING 만료 대상 주문 PK
     * @return 실제로 FAIL 처리까지 완료한 경우 orderId, 그 외(이미 처리됨/락 선점 실패)는
     *         {@link Optional#empty()}
     */
    public Optional<Long> tryExpirePendingOrder(Long orderId) {
        // 기다리지 않고 바로 시도한다. 컨슈머와 배치 둘 다 이 메서드로 들어오므로, 못 잡으면 다른 경로가
        // 이미 처리 중인 것으로 보고 블로킹 없이 바로 양보한다.
        return orderStatusLock.tryExecuteWithLock(orderId,
                () -> doProcess(orderId),
                () -> {
                    log.info("[PendingOrder] 다른 경로가 이미 처리 중(락 선점 실패) — 스킵, orderId={}", orderId);
                    return Optional.empty();
                });
    }

    private Optional<Long> doProcess(Long orderId) {
        TicketOrderStatus status;
        try {
            status = paymentTransactionService.getOrderStatus(orderId);
        } catch (TicketException e) {
            log.warn("[PendingOrder] 주문 조회 실패, 스킵 — orderId={}, reason={}", orderId, e.getMessage());
            return Optional.empty();
        }

        // PortOne 호출 전 재확인 — 그 사이 confirm() 또는 웹훅이 이미 상태를 바꿨으면
        // PortOne에 취소를 잘못 요청하지 않도록 여기서 건너뛴다.
        if (status != TicketOrderStatus.PENDING) {
            log.debug("[PendingOrder] 이미 처리된 주문 스킵(사전 재확인) — orderId={}, status={}", orderId, status);
            return Optional.empty();
        }

        boolean hasPortOnePaymentRecord = cancelPaymentByAdmin(orderId);

        if (hasPortOnePaymentRecord) {
            // PortOne에 실제 결제 기록이 있어 취소됨(또는 이미 취소돼 있음) — 관리자 자동 취소는 웹훅을 보내지
            // 않으므로 여기서 직접 FAIL을 확정한다. 취소 직후 확정이 실패해 PENDING으로 남아도, 다음 배치가 다시
            // 집으면 PortOne이 "이미 취소됨"을 돌려줘 이 분기로 다시 들어와 확정된다.
            if (paymentTransactionService.batchFailIfPending(orderId).isPresent()) {
                log.info("[PendingOrder] PortOne 취소 후 PENDING → FAIL 처리 완료 — orderId={}", orderId);
                return Optional.of(orderId);
            }
            log.debug("[PendingOrder] 이미 처리된 주문 스킵 — orderId={}", orderId);
            return Optional.empty();
        }

        // PortOne에 결제 기록 자체가 없는 경우 — 취소할 대상이 없으므로 여기서 직접 FAIL 확정한다.
        boolean processed = paymentTransactionService.batchFailIfPending(orderId).isPresent();

        if (processed) {
            log.info("[PendingOrder] PENDING → FAIL 처리 완료 — orderId={}", orderId);
            return Optional.of(orderId);
        }

        log.debug("[PendingOrder] 이미 처리된 주문 스킵 — orderId={}", orderId);
        return Optional.empty();
    }

    /**
     * @return PortOne에 실제 결제 기록이 있어 취소한 뒤 직접 FAIL 확정이 필요하면 {@code true}
     *         (취소 API가 정상 처리된 경우는 물론, 이미 취소된 상태({@link PaymentAlreadyCancelledException})라
     *         PortOne이 이미 결제 기록을 갖고 있는 경우도 포함), 결제 기록 자체가 없거나
     *         ({@link PaymentRecordNotFoundException}) 아직 승인 전 상태라 취소할 대상이 없어
     *         ({@link PaymentNotPaidException}) 취소 없이 DB만 FAIL 확정하면 되는 경우 {@code false}.
     *
     *         <p>{@link com.yeogong.demo.payment.exception.PgProviderFailureException}(PG사 자체 오류)은
     *         일부러 여기서 잡지 않는다 — 취소 성공 여부를 알 수 없는 상태에서 true/false 어느 쪽으로 단정해도
     *         돈이 오간 상태와 DB 상태가 어긋날 위험이 있으므로, 예외를 그대로 전파시켜 호출부(배치 skipLimit,
     *         큐 컨슈머의 catch-and-continue)가 각자의 방식으로 실패를 흡수하고 수동 확인/재시도로 이어지게 한다.</p>
     */
    private boolean cancelPaymentByAdmin(Long orderId) {
        String paymentId = orderPort.findPaymentKeyByOrderId(orderId)
                .orElseThrow(() -> new TicketException("결제 식별자를 찾을 수 없습니다. orderId=" + orderId));
        try {
            paymentClientService.cancelPaymentByAdmin(paymentId, null);
            log.info("PortOne 자동 취소 완료 - orderId={}", orderId);
            return true;
        } catch (PaymentRecordNotFoundException e) {
            log.info("[PendingOrder] PortOne에 결제건이 존재하지 않음 — DB만 FAIL 처리 - orderId={}, reason={}",
                    orderId, e.getMessage());
            return false;
        } catch (PaymentNotPaidException e) {
            // 고객이 PortOne 결제 UI를 열지 않았거나 confirm()이 한 번도 성공하지 못해 PortOne 쪽
            // 결제가 아직 READY(미승인)로 남아있는 경우 — 승인된 적이 없으니 취소할 대상도 없고,
            // 뒤이어 올 취소 웹훅도 없다. PaymentRecordNotFoundException과 결말이 같으므로
            // 직접 DB를 FAIL 확정하도록 false를 반환한다.
            log.info("[PendingOrder] PortOne 결제가 아직 승인되지 않음(READY) — DB만 FAIL 처리 - orderId={}, reason={}",
                    orderId, e.getMessage());
            return false;
        } catch (PaymentAlreadyCancelledException e) {
            // 이미 취소된 결제건 — 앞선 실행이 PortOne 취소 후 FAIL 확정에 실패했거나 다른 경로가 먼저 취소한
            // 경우. PortOne에 결제 기록 자체는 있으므로 직접 FAIL 확정이 필요하다(true).
            log.info("[PendingOrder] 이미 취소 처리된 결제건 — 직접 FAIL 확정 필요 - orderId={}, reason={}",
                    orderId, e.getMessage());
            return true;
        } catch (PaymentClientException e) {
            log.error("⚠️ PortOne 자동 취소 실패 — 수동 확인 필요 - orderId={}, reason={}",
                    orderId, e.getMessage());
            throw new TicketException("결제 취소 처리중 에러발생");
        }
    }
}

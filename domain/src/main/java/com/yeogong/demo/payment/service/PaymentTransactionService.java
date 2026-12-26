package com.yeogong.demo.payment.service;

import com.yeogong.demo.alarm.TicketAlarm;
import com.yeogong.demo.alarm.TicketAlarmKind;
import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.port.OrderStockPort;
import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.event.event.TicketMailEvent;
import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.payment.dto.CancelAmountPreview;
import com.yeogong.demo.payment.dto.PaymentCancelResult;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.OrderEvent;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.AlreadyProcessedOrderException;
import com.yeogong.demo.payment.exception.InvalidOrderStatusTransitionException;
import com.yeogong.demo.ticket.dto.TicketPurchaseCancelItem;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.policy.AppliedDiscountNames;
import com.yeogong.demo.ticket.exception.TicketException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentTransactionService {

    private final OrderPort orderPort;
    private final OrderStockPort orderStockPort;
    private final TicketPurchaseLogPort ticketPurchaseLogPort;
    private final OrderStatusTransitionService orderStatusTransitionService;
    private final OutboxEventPublisher outboxEventPublisher;
    private final PlatformTransactionManager transactionManager;

    /**
     * 결제 금액을 검증하고 Order를 SUCCESS로 확정한다.
     *
     * <p>PENDING 상태인 주문만 조회한다. 이미 SUCCESS·FAIL·CANCEL 등으로
     * 전환된 주문이 들어오면 "이미 처리된 주문" 예외로 즉시 차단된다.</p>
     *
     * <p>금액 검증은 {@code order.paidAmount}(주문 생성 시 할인 적용 후 기록된 최종 금액)와
     * 비교한다. 캐시나 별도 산출 없이 DB 단일 원천을 사용한다.</p>
     *
     * <p>{@code authenticatedMemberId}가 {@code null}이면 회원 검증을 건너뛴다.
     * 웹훅처럼 인증 주체가 없는 시스템 호출 경로에서 사용한다.</p>
     *
     * <p>{@code paymentMethod}는 호출부가 PortOne 응답에서 얻어 넘기는 결제수단 한글 라벨이다.
     * 조회에 실패했으면 {@code null}을 넘기면 되고, 그 경우 이 메서드는
     * {@code order.paymentMethod}를 {@code null}로 남겨둔다 — 부가 정보라 확정 자체를 막지 않는다.</p>
     *
     * <p>{@link OrderStatusTransitionService}를 거치지 않는다 — PENDING 조회 자체는 잠금 없는 읽기라 동시에 두
     * 경로가 통과할 수 있지만, 최종 전이는 {@link #claimStatus} 조건부 UPDATE(PENDING일 때만 SUCCESS)가
     * 정한다. 늦은 쪽은 0행을 받아 "이미 처리된 주문"으로 끝난다.</p>
     */
    @Transactional
    public Order confirmSuccess(Long orderId,
                                Long authenticatedMemberId, LocalDateTime paidAt,
                                Long amount, String paymentMethod) {
        Order order = orderPort
                .findByOrderIdAndTicketOrderStatus(orderId, TicketOrderStatus.PENDING)
                .orElseThrow(() -> new AlreadyProcessedOrderException("이미 처리된 주문입니다: " + orderId));

        if (authenticatedMemberId != null) {
            validateMember(order, authenticatedMemberId);
        }
        validatePrice(amount, order.getPaidAmount());

        if (!claimStatus(orderId, TicketOrderStatus.PENDING, TicketOrderStatus.SUCCESS)) {
            throw new AlreadyProcessedOrderException("이미 처리된 주문입니다: " + orderId);
        }
        order.confirmSuccess();
        order.updatePaidAt(paidAt);
        // 호출부(PaymentService#confirm/PaymentWebhookService)가 PortOne
        // 응답에서 얻은 결제수단 라벨을 넘겨준다. 조회 실패로 null이 넘어와도 그대로 저장한다
        // (부가 정보라 결제 확정 자체를 막지 않음).
        order.updatePaymentMethod(paymentMethod);

        log.info("결제 성공 DB 처리 완료 - orderId={}, paidAmount={}", orderId, amount);
        return order;
    }

    /**
     * 사용자 confirm() 경로 전용 — {@link #confirmSuccess} + 예매 성공 안내 메일 outbox 적재를 한 트랜잭션으로 묶는다.
     * 웹훅이 먼저 확정한 경우({@link #confirmSuccessAndNotify})는 메일 대상이 아니다.
     */
    @Transactional
    public Order confirmSuccessAndMail(Long orderId, Long authenticatedMemberId, LocalDateTime paidAt,
                                       Long amount, String paymentMethod) {
        Order order = confirmSuccess(orderId, authenticatedMemberId, paidAt, amount, paymentMethod);
        publishTicketMailEvent(order, EmailType.TICKET_PAYMENT_SUCCESS, order.getPaidAmount(), order.getPaidAt());
        return order;
    }

    /**
     * Order를 FAIL로 전환하고 TicketPurChaseLog 합산 수량만큼 TicketDate 재고를 원자적으로 복원한다.
     *
     * <p>PENDING 상태에서만 허용된다 — 이전에는 이 메서드 자체엔 상태 가드가 없어 호출부(webhook 스위치문,
     * confirm() 실패 폴백)가 PENDING만 골라 호출한다는 전제에 의존했다. 지금은 {@link OrderStatusTransitionService}가
     * 그 전제를 명시적으로 강제한다.</p>
     *
     * <p>트랜잭션을 걸지 않는다 — 주문은 짧은 읽기 전용 트랜잭션으로 읽고, 쓰기(상태·금액·구매 로그·재고·outbox)는
     * {@link OrderStockPort#releaseOrder} 한 문장으로 자동 커밋한다(회차 행 잠금을 짧게, 그 메서드 설명 참고).
     * 상태 선점은 그 문장의 조건부 UPDATE가 맡는다.</p>
     */
    public PaymentCancelResult confirmFail(Long orderId) {
        return confirmFail(orderId, false);
    }

    private PaymentCancelResult confirmFail(Long orderId, boolean notify) {
        ReleasePlan plan = readOnly(() -> {
            Order order = orderPort.findById(orderId)
                    .orElseThrow(() -> new TicketException("주문을 찾을 수 없습니다: " + orderId));
            TicketOrderStatus observed = order.getTicketOrderStatus();
            orderStatusTransitionService.assertTransition(observed, OrderEvent.CONFIRM_FAIL);
            return new ReleasePlan(order, observed, ticketDateIdOf(order), List.of(),
                    notify ? ticketAlarm(order, TicketAlarmKind.PAYMENT_FAIL) : null);
        });
        Order order = plan.order();
        // 호출부(PortOne 취소 웹훅의 PENDING 분기, confirm 금액 불일치 후 관리자 전액 취소)는 모두 결제대기 취소라 전액 환불로 기록한다.
        order.failPaymentWithFullRefund();

        OrderStockPort.ReleaseOutcome outcome = release(plan);
        if (!outcome.claimed()) {
            throw new AlreadyProcessedOrderException("이미 처리된 주문입니다: " + orderId);
        }
        Long ticketDateId = plan.ticketDateId();
        if (outcome.stockRestored()) {
            log.info("결제 실패 재고 복원 완료 - ticketDateId={}, restoredCount={}", ticketDateId, outcome.restoredCount());
        } else {
            log.warn("재고 복원 실패 (정원 초과 또는 ID 오류) - ticketDateId={}, restoredCount={}",
                    ticketDateId, outcome.restoredCount());
        }

        log.info("결제 실패 DB 처리 완료 - orderId={}, ticketDateId={}, restoredCount={}",
                orderId, ticketDateId, outcome.restoredCount());
        return new PaymentCancelResult(ticketDateId, outcome.restoredCount(), order);
    }

    /**
     * PortOne 취소 전 사전 검증 — 회원 일치, SUCCESS 상태, 실제 구매 내역 존재 여부,
     * 그리고 요청한 취소 금액이 관람일까지 남은 일수 기준 환불 정책({@link Order#calculateRefundAmount})으로
     * 계산한 예상 환불액과 일치하는지 체크한다.
     *
     * <p>고객 취소 요청 시점(now)에는 아직 {@code order.cancelAt}이 확정되지 않았으므로(실제 CANCEL 전환은
     * PortOne 취소 완료 후 웹훅에서 {@link Order#cancelOrder(LocalDateTime, long)}가 처리) {@link LocalDateTime#now()}를
     * 기준 시각으로 넘겨 같은 정책으로 미리 계산한다.</p>
     *
     * <p>소비자가 직접 취소를 요청하는 경로({@code PaymentService#cancelPayment})는 이제 취소 시점에
     * 다시 계산하지 않고 GET 조회 시점에 캐싱해둔 값을 그대로 쓰므로 이 메서드를 타지 않는다
     * ({@link #assertCancellable}만 재사용) — 여기서의 재계산·비교는 관리자 환불(adminCancelPayment)
     * 전용으로 남는다.</p>
     */
    // 조회·검증만 한다 — adminCancelPayment가 트랜잭션 없이 단독으로 호출하므로 readOnly로 짧게 끝낸다.
    @Transactional(readOnly = true)
    public void validateForCancel(Long orderId, Long authenticatedMemberId,
                                  Long cancelAmount) {
        Order order = assertCancellable(orderId, authenticatedMemberId);

        Long expectedRefundAmount = order.calculateRefundAmount(LocalDateTime.now());

        if (!expectedRefundAmount.equals(cancelAmount)) {
            log.info("취소 금액과 예상 환불 금액이 일치하지 않음 - 요청 취소금액:{}, 예상 환불금액:{}",
                    cancelAmount, expectedRefundAmount);
            throw new TicketException("취소 금액과 결제 금액이 일치하지않습니다");
        }
    }

    /**
     * PortOne 취소 전 사전 검증 중 금액과 무관한 부분 — 회원 일치, SUCCESS 상태, 실제 구매 내역 존재 여부,
     * 그리고 취소 가능 여부(티켓 미수령 + 공연 시작 전).
     *
     * <p>{@link #validateForCancel}(관리자 환불 등, 취소 시점에 정책 금액을 새로 계산해 요청 금액과
     * 비교해야 하는 경로)과 {@link #calculateExpectedCancelAmount}(소비자 취소 예상 금액 GET 조회,
     * 취소 시점엔 이미 캐싱된 값을 그대로 쓰므로 여기서 금액 계산이 필요 없는 경로)가 공유한다 — 즉
     * 아래 취소 가능 여부 판단은 관리자 환불 경로에도 동일하게 적용된다.</p>
     */
    // 조회·검증만 한다 — PaymentService.cancelPayment가 트랜잭션 없이 단독으로 호출하므로 readOnly로
    // 짧게 끝낸다(validateForCancel/calculateExpectedCancelAmount처럼 바깥 트랜잭션이 있으면 그대로 합류).
    @Transactional(readOnly = true)
    public Order assertCancellable(Long orderId, Long authenticatedMemberId) {
        Order order = orderPort.findById(orderId)
                .orElseThrow(() -> new TicketException("주문을 찾을 수 없습니다: " + orderId));

        validateMember(order, authenticatedMemberId);

        order.assertPaymentConfirmed();

        List<TicketPurChaseLog> ticketPurChaseLogs =
                ticketPurchaseLogPort.findByOrder_OrderId(orderId);

        if (ticketPurChaseLogs.isEmpty()) {
            throw new TicketException("실제 구매 티켓 내역이 없습니다");
        }

        order.assertCancellableAt(LocalDateTime.now());

        return order;
    }

    /**
     * 소비자 취소 요청({@code PaymentService#cancelPayment})의 DB 검증 — SUCCESS 상태 확인과
     * {@link #assertCancellable}를 readOnly 트랜잭션 하나에서 끝낸다.
     *
     * <p>예전엔 상태 조회({@link #getOrderStatus})와 취소 가능 검증이 각자 트랜잭션을 열어 같은 주문을 두 번 읽고
     * 커넥션도 두 번 빌렸다 — k6 혼합 부하(조회 + 예매·취소)에서 취소 한 건이 커넥션을 5번 빌려, 모든 요청이 나눠 쓰는
     * 풀을 압박했다. 한 트랜잭션 안에서는 두 번째 {@code findById}가 영속성 컨텍스트에서 바로 나와 SELECT도 한 번이다.
     * SUCCESS가 아닌 주문(PENDING·FAIL·CANCEL)은 소유권 검증보다 먼저 막는다 — 예전 순서 그대로다.</p>
     */
    @Transactional(readOnly = true)
    public Order assertUserCancellable(Long orderId, Long authenticatedMemberId) {
        TicketOrderStatus currentStatus = getOrderStatus(orderId);
        if (currentStatus != TicketOrderStatus.SUCCESS) {
            log.warn("SUCCESS 상태가 아닌 주문의 사용자 취소 요청 차단 — orderId={}, status={}", orderId, currentStatus);
            throw new TicketException("결제 확인이 완료된 주문만 취소할 수 있습니다. 현재 상태: " + currentStatus);
        }
        return assertCancellable(orderId, authenticatedMemberId);
    }

    /**
     * 취소 진행 시점(GET)에 관람일까지 남은 일수 기준 환불 정책으로 예상 취소 금액을 계산한다.
     *
     * <p>소비자가 직접 취소를 요청하는 API({@code PaymentService#previewCancelAmount}) 전용 —
     * 계산 결과는 호출부가 Redis에 캐싱해 실제 취소 처리 시점({@code PaymentService#cancelPayment})에
     * 그대로 소비한다. 관리자 환불(adminCancelPayment)은 여전히 {@link #validateForCancel}이
     * 취소 처리 시점에 직접 재계산한다 — 이 캐시 경로를 타지 않는다.</p>
     *
     * <p>반환값의 {@code memberId}는 이 조회를 요청한 회원 — Redis에 함께 캐싱되어, 실제 취소 처리
     * 시점에 그 요청을 보낸 회원과 일치하는지 재확인하는 데 쓰인다.</p>
     */
    @Transactional
    public CancelAmountPreview calculateExpectedCancelAmount(Long orderId, Long authenticatedMemberId) {
        Order order = assertCancellable(orderId, authenticatedMemberId);

        Long expectedRefundAmount = order.calculateRefundAmount(LocalDateTime.now());
        Long currentCancelableAmount = order.getPaidAmount();

        log.info("취소 예상 금액 계산 완료 - orderId={}, expectedRefundAmount={}, currentCancelableAmount={}",
                orderId, expectedRefundAmount, currentCancelableAmount);
        return new CancelAmountPreview(expectedRefundAmount, currentCancelableAmount, authenticatedMemberId,
                order.getPaymentMethod(), order.getEnableDate());
    }

    /**
     * 전체 취소 — Order를 CANCEL로 전환하고 모든 TicketPurChaseLog를 0으로 만든 뒤 재고를 원자적으로 복원한다.
     *
     * <p>PortOne 검증 없이(정책 계산값을 그대로 신뢰해) 즉시 확정하는 경로 전용이다 — 무료 주문 취소는
     * PortOne 결제 자체가 없어서, 유료 주문 취소는 {@code PaymentService#cancelPayment}/{@code #adminCancelPayment}가
     * 바로 앞에서 PortOne 취소 API 성공 응답을 이미 받아서 호출한다. 환불액은 다시 계산하지 않고 호출부가
     * PortOne에 실제로 요청한 금액({@code refundAmount} — 소비자 취소는 캐시된 예상 환불액, 관리자 환불은 요청
     * 금액, 무료·0원 취소는 0)을 그대로 저장한다. 이 호출이 실패해도 뒤이어 오는 {@code Transaction.Cancelled} 웹훅이
     * PortOne이 실제로 처리한 금액으로 재확인·보정한다 — 그 경로는 {@link #webhookConfirmCancel}을 쓴다.</p>
     *
     * <p>트랜잭션을 걸지 않는다 — {@link #confirmFail}과 같은 이유와 방식.</p>
     */
    public PaymentCancelResult confirmCancel(Long orderId, LocalDateTime cancelledAt, long refundAmount) {
        ReleasePlan plan = readOnly(() -> {
            Order order = orderPort.findById(orderId)
                    .orElseThrow(() -> new TicketException("주문을 찾을 수 없습니다: " + orderId));

            TicketOrderStatus observed = order.getTicketOrderStatus();
            try {
                orderStatusTransitionService.assertTransition(observed, OrderEvent.CANCEL);
            } catch (InvalidOrderStatusTransitionException e) {
                log.error("⚠️ PortOne 취소 완료 후 DB 상태 불일치 - orderId={}, status={}", orderId, observed);
                throw new TicketException(
                        "주문 상태 불일치 - PortOne 취소 완료 후 DB 처리 실패 (orderId=" + orderId + ")");
            }
            // 사용자·관리자 취소 모두 이 경로로 확정된다 — 웹훅이 먼저 잡은 취소(webhookConfirmCancel)는 메일 대상이 아니다.
            // 구매 로그 수량은 release가 0으로 지우므로, 메일 본문(매수·상품 금액)은 그 전인 여기서 만든다.
            List<OutboxEvent> events = ticketMailPayload(order, EmailType.TICKET_CANCEL, refundAmount, cancelledAt)
                    .map(payload -> List.of(outboxEventPublisher.prepare(OutboxEventType.TICKET_MAIL, payload)))
                    .orElse(List.of());
            return new ReleasePlan(order, observed, ticketDateIdOf(order), events, null);
        });
        Order order = plan.order();

        // 여기서 환불액을 다시 계산하지 않는다 — 예상 금액 조회 시점과 지금 사이에 자정(일수 구간)이나 예매 후
        // 유예시간 경계를 넘으면 PortOne에 실제 환불한 금액과 달라질 수 있다. 호출부가 PortOne에 요청한 금액을 그대로 저장한다.
        order.cancelOrder(cancelledAt, refundAmount);

        // 상태 선점·구매 로그 0·재고 복원·취소 메일 outbox를 한 문장으로 — 선점에 실패하면 아무것도 쓰지 않는다.
        OrderStockPort.ReleaseOutcome outcome = release(plan);
        if (!outcome.claimed()) {
            throw new TicketException(
                    "주문 상태 불일치 - 다른 경로가 먼저 상태를 바꿈 (orderId=" + orderId + ")");
        }
        Long ticketDateId = plan.ticketDateId();
        if (!outcome.stockRestored()) {
            log.warn("재고 복원 실패 (정원 초과 또는 ID 오류) - ticketDateId={}, restoredCount={}",
                    ticketDateId, outcome.restoredCount());
        }

        log.info("결제 전체 취소 DB 처리 완료 - orderId={}, ticketDateId={}, restoredCount={}",
                orderId, ticketDateId, outcome.restoredCount());
        return new PaymentCancelResult(ticketDateId, outcome.restoredCount(), order);
    }


    /**
     * orderId가 authenticatedMemberId 소유인지만 저비용으로 확인한다.
     *
     * <p>confirm()에서 Redis 구매 토큰을 소비(GET+DEL)하기 전에 먼저 호출한다.
     * orderId는 auto-increment PK라 예측 가능하므로, 소유권 검증보다 토큰 소비가 먼저
     * 일어나면 로그인한 임의 사용자가 남의 orderId로 confirm을 먼저 호출해 실제
     * 소유자의 구매 토큰만 지워버리는(confirm 방해) 문제가 생길 수 있다.</p>
     */
    @Transactional(readOnly = true)
    public void assertOwnership(Long orderId, Long authenticatedMemberId) {
        if (!orderPort.existsByOrderIdAndMember_Id(orderId, authenticatedMemberId)) {
            log.warn("주문 소유권 검증 실패 - orderId={}, authenticatedMemberId={}", orderId, authenticatedMemberId);
            throw new TicketException("주문을 찾을 수 없습니다.");
        }
    }

    /**
     * 주문의 현재 결제 상태를 조회한다.
     */
    @Transactional(readOnly = true)
    public TicketOrderStatus getOrderStatus(Long orderId) {
        return orderPort.findById(orderId)
                .map(Order::getTicketOrderStatus)
                .orElseThrow(() -> new TicketException("주문을 찾을 수 없습니다: " + orderId));
    }

    // ═══════════════════════════════════════════════════════════════════════
    //  웹훅 전용 메서드
    // ═══════════════════════════════════════════════════════════════════════

    /**
     * [Webhook] Transaction.Cancelled — SUCCESS 주문을 CANCEL로 전환하고
     * 남은 TicketPurChaseLog 수량만큼 재고를 원자적으로 복원한다.
     *
     * <p>{@code confirmSuccess}가 PortOne 실결제 금액을 {@code order.paidAmount}와 비교하듯,
     * 여기서도 PortOne이 실제로 취소 처리한 금액({@code actualCancelledAmount} — PortOne에서 조회한
     * {@code CancelledPayment}에서 추출)을 {@code order.calculateRefundAmount(cancelledAt)}(정책상
     * 기대 환불액)와 비교한다. 다만 이 시점엔 PortOne 쪽에서 실제로 돈이 이미 움직인 뒤이므로, 불일치가
     * 발견돼도 처리를 막지 않고 PortOne이 보고한 실제 금액을 그대로 DB에 반영한다 — 대신 이상 상황을
     * 로그로 크게 남겨 사후 조사할 수 있게 한다.</p>
     *
     * <p>트랜잭션을 걸지 않는다 — {@link #confirmFail}과 같은 이유와 방식.</p>
     */
    public PaymentCancelResult webhookConfirmCancel(Long orderId, LocalDateTime cancelledAt,
                                                    long actualCancelledAmount) {
        return webhookConfirmCancel(orderId, cancelledAt, actualCancelledAmount, false);
    }

    private PaymentCancelResult webhookConfirmCancel(Long orderId, LocalDateTime cancelledAt,
                                                     long actualCancelledAmount, boolean notify) {
        long[] expectedRefundAmount = new long[1];
        ReleasePlan plan = readOnly(() -> {
            Order order = orderPort.findById(orderId)
                    .orElseThrow(() -> new TicketException("주문을 찾을 수 없습니다: " + orderId));

            TicketOrderStatus status = order.getTicketOrderStatus();
            try {
                orderStatusTransitionService.assertTransition(status, OrderEvent.CANCEL);
            } catch (InvalidOrderStatusTransitionException e) {
                log.error("⚠️ [Webhook] 전체 취소 처리 불가 상태 — orderId={}, status={}", orderId, status);
                throw new TicketException("취소 처리 불가 상태: " + status);
            }
            expectedRefundAmount[0] = order.calculateRefundAmount(cancelledAt);
            return new ReleasePlan(order, status, ticketDateIdOf(order), List.of(),
                    notify ? ticketAlarm(order, TicketAlarmKind.MEMBER_CANCEL) : null);
        });
        Order order = plan.order();
        order.cancelOrder(cancelledAt, actualCancelledAmount);

        OrderStockPort.ReleaseOutcome outcome = release(plan);
        if (!outcome.claimed()) {
            throw new TicketException("취소 처리 불가 상태: 다른 경로가 먼저 상태를 바꿈 (orderId=" + orderId + ")");
        }

        if (expectedRefundAmount[0] != actualCancelledAmount) {
            log.error("⚠️ [Webhook] PortOne 실제 취소 금액과 정책상 예상 환불액 불일치 — orderId={}, " +
                            "expected={}, actual={} — PortOne이 실제로 처리한 금액을 그대로 반영한다",
                    orderId, expectedRefundAmount[0], actualCancelledAmount);
        }

        Long ticketDateId = plan.ticketDateId();
        if (!outcome.stockRestored()) {
            log.warn("[Webhook] 재고 복원 실패 (정원 초과 또는 ID 오류) — ticketDateId={}, restoredCount={}",
                    ticketDateId, outcome.restoredCount());
        }

        log.info("[Webhook] 전체 취소 DB 처리 완료 — orderId={}, ticketDateId={}, restoredCount={}",
                orderId, ticketDateId, outcome.restoredCount());
        return new PaymentCancelResult(ticketDateId, outcome.restoredCount(), order);
    }

    // ═══════════════════════════════════════════════════════════════════════
    //  배치 전용 메서드
    // ═══════════════════════════════════════════════════════════════════════

    /**
     * [Batch 전용] PENDING 상태인 경우에만 원자적으로 FAIL로 전환하고 재고를 복원한다.
     *
     * <p>{@code confirmSuccess}와 동일한 이유로 {@link OrderStatusTransitionService}를 거치지 않는다 —
     * 최종 전이는 {@link OrderStockPort#releaseOrder}의 조건부 UPDATE(PENDING일 때만 FAIL)가 정하고, 0행이면 이미
     * 처리된 주문으로 보고 빈 값을 돌려준다.</p>
     *
     * <p>결제 실패는 어느 경로로 확정되든 알림을 보낸다 — FAIL로 전환했으면 TICKET_NOTIFICATION(PAYMENT_FAIL)을
     * 같은 문장에서 outbox에 적재한다. 이미 처리된 주문(빈 값)이면 적재하지 않는다. 트랜잭션은 {@link #confirmFail}과
     * 같은 이유로 걸지 않는다.</p>
     */
    public Optional<PaymentCancelResult> batchFailIfPending(Long orderId) {
        // 결제대기 만료 정리·관리자 PENDING 취소 — 전액 환불로 기록
        return failIfPending(orderId);
    }

    /** PENDING일 때만 FAIL로 확정한다(전액 환불로 기록). 결제 실패는 경로와 상관없이 TICKET_NOTIFICATION(PAYMENT_FAIL)을 함께 적재한다. */
    private Optional<PaymentCancelResult> failIfPending(Long orderId) {
        ReleasePlan plan = readOnly(() -> orderPort
                .findByOrderIdAndTicketOrderStatus(orderId, TicketOrderStatus.PENDING)
                .map(order -> new ReleasePlan(order, TicketOrderStatus.PENDING, ticketDateIdOf(order), List.of(),
                        ticketAlarm(order, TicketAlarmKind.PAYMENT_FAIL)))
                .orElse(null));
        if (plan == null) {
            return Optional.empty();
        }
        Order order = plan.order();
        order.failPaymentWithFullRefund();

        OrderStockPort.ReleaseOutcome outcome = release(plan);
        if (!outcome.claimed()) {
            return Optional.empty();
        }

        Long ticketDateId = plan.ticketDateId();
        if (ticketDateId == null) {
            log.warn("[Batch] ticketDate 미설정 PENDING 주문 FAIL 처리 — orderId={}", orderId);
            return Optional.of(new PaymentCancelResult(null, 0L, order));
        }
        long restoredCount = outcome.restoredCount();
        if (restoredCount > 0) {
            if (outcome.stockRestored()) {
                log.info("[Batch] 재고 복원 완료 — ticketDateId={}, restoredCount={}", ticketDateId, restoredCount);
            } else {
                log.warn("[Batch] 재고 복원 실패(정원 초과 또는 ID 오류) — ticketDateId={}, restoredCount={}",
                        ticketDateId, restoredCount);
            }
        } else {
            log.debug("[Batch] 구매 로그 없음 — 재고 복원 생략, orderId={}", orderId);
        }

        log.info("[Batch] PENDING→FAIL DB 처리 완료 — orderId={}, ticketDateId={}, restoredCount={}",
                orderId, ticketDateId, restoredCount);
        return Optional.of(new PaymentCancelResult(ticketDateId, restoredCount, order));
    }

    // ═══════════════════════════════════════════════════════════════════════
    //  알림 포함 변형 — DB 확정과 TICKET_NOTIFICATION outbox 적재를 한 트랜잭션(재고를 되돌리는 경로는 한 문장)으로
    //  묶어, "커밋은 됐는데 알림 발행 단계에서 앱이 죽어 알림이 유실"되는 gap을 없앤다.
    //
    //  알림은 아래 경우에만 보낸다.
    //  - 결제 실패(FAIL) 확정: 경로와 상관없이 항상(confirmFailAndNotify, batchFailIfPending).
    //  - 결제완료→취소(SUCCESS→CANCEL): 웹훅이 먼저 잡아 DB에 아직 반영되지 않았던 경우만(webhookConfirmCancelAndNotify).
    //    사용자·관리자 취소처럼 우리 쪽에서 먼저 확정한 정상 절차(confirmCancel)는 보내지 않는다.
    //  - 결제 성공(PENDING→SUCCESS): 웹훅이 먼저 잡아 DB에 아직 반영되지 않았던 경우만(confirmSuccessAndNotify).
    //    사용자 confirm()이 먼저 확정한 정상 절차(confirmSuccess)는 보내지 않는다.
    //  두 웹훅 변형 모두 조건부 UPDATE로 상태를 선점해야만 진행되므로, DB가 이미 바뀌어 있으면 예외로 끝나 발행되지 않는다.
    // ═══════════════════════════════════════════════════════════════════════

    /** [Webhook] confirmSuccess + TICKET_NOTIFICATION(ACCEPT) outbox 발행을 한 트랜잭션으로 묶는다. */
    @Transactional
    public Order confirmSuccessAndNotify(Long orderId, LocalDateTime paidAt, Long amount, String paymentMethod) {
        Order order = confirmSuccess(orderId, null, paidAt, amount, paymentMethod);
        TicketAlarm.of(order, TicketAlarmKind.ACCEPT).ifPresent(alarm ->
                outboxEventPublisher.publish(OutboxEventType.TICKET_NOTIFICATION, alarm.toEvent(order)));
        return order;
    }

    /** [Webhook] confirmFail + TICKET_NOTIFICATION(PAYMENT_FAIL) outbox 적재를 한 문장으로 묶는다. */
    public PaymentCancelResult confirmFailAndNotify(Long orderId) {
        return confirmFail(orderId, true);
    }

    /** [Webhook] webhookConfirmCancel + TICKET_NOTIFICATION(MEMBER_CANCEL) outbox 적재를 한 문장으로 묶는다. */
    public PaymentCancelResult webhookConfirmCancelAndNotify(Long orderId, LocalDateTime cancelledAt,
                                                              long actualCancelledAmount) {
        return webhookConfirmCancel(orderId, cancelledAt, actualCancelledAmount, true);
    }

    /** 수신을 끈·탈퇴한 회원이면 null — 알림 outbox를 적재하지 않는다({@link TicketAlarm#of}). */
    private static TicketAlarm ticketAlarm(Order order, TicketAlarmKind kind) {
        return TicketAlarm.of(order, kind).orElse(null);
    }

    private void publishTicketMailEvent(Order order, EmailType mailType, long amount, LocalDateTime occurredAt) {
        ticketMailPayload(order, mailType, amount, occurredAt)
                .ifPresent(payload -> outboxEventPublisher.publish(OutboxEventType.TICKET_MAIL, payload));
    }

    /**
     * 회원이 이메일 알림을 껐으면 빈 값 — 메일을 적재하지 않는다. 지연 로딩 연관(회원·공연)과 구매 로그를 읽으므로
     * 호출부 트랜잭션 안에서 불러야 한다.
     */
    private Optional<TicketMailEvent> ticketMailPayload(Order order, EmailType mailType, long amount,
                                                        LocalDateTime occurredAt) {
        Member member = order.getMember();
        if (!Boolean.TRUE.equals(member.getEmailNotificationEnabled())) {
            log.info("이메일 알림 수신 비활성화 - 예매 안내 메일 생략, orderId={}, type={}", order.getOrderId(), mailType);
            return Optional.empty();
        }
        // 매수·상품 금액은 취소돼도 바뀌지 않는 originalCount로 센다 — count는 취소 시 0으로 지워진다.
        long ticketCount = 0L;
        long originalAmount = 0L;
        // 할인명을 구매 요청에 담긴 순서대로 이어 붙이려고 id 순으로 읽는다.
        List<TicketPurChaseLog> purchaseLogs =
                ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(order.getOrderId());
        for (TicketPurChaseLog purchaseLog : purchaseLogs) {
            ticketCount += purchaseLog.getOriginalCount();
            originalAmount += purchaseLog.getUnitPrice() * purchaseLog.getOriginalCount();
        }
        return Optional.of(new TicketMailEvent(
                mailType,
                member.getEmail(),
                member.getNickName(),
                order.getPerformance().getTitle(),
                order.getEnableDate(),
                amount,
                order.getPaymentKey(),
                order.resolveBuyerName(),
                order.getPerformance().getVenue_name(),
                ticketCount,
                AppliedDiscountNames.join(purchaseLogs.stream()
                        .map(l -> new AppliedDiscountNames.AppliedDiscount(
                                l.getAppliedDiscountType(), l.getAppliedDiscountValue(), l.getAppliedDiscountName()))),
                order.getPaymentMethod(),
                occurredAt,
                originalAmount,
                order.resolveDiscountAmount(),
                order.getOriginalPaidAmount()));
    }

    // ── 재고를 되돌리는 경로(confirmFail·confirmCancel·webhookConfirmCancel·failIfPending) 공통 ──────────────

    /**
     * 읽기 단계 결과 — 쓰기 문장에 넘길 주문(도메인 메서드로 바꿀 대상), 선점 조건이 될 읽은 시점 상태, 회차 id,
     * 같은 문장으로 적재할 outbox 행, 주문 알림 수신자(없으면 null). 연관(회원·공연·회차)이 필요한 값은 모두 읽기 트랜잭션
     * 안에서 꺼내 둔다. 주문 알림 outbox는 본문에 확정된 환불·실패 금액이 들어가야 해서 도메인 메서드를 적용한 뒤
     * {@link #release}에서 만든다.
     */
    private record ReleasePlan(Order order, TicketOrderStatus observed, Long ticketDateId, List<OutboxEvent> events,
                               TicketAlarm alarm) {
    }

    /** 짧은 읽기 전용 트랜잭션 — 지연 로딩 연관(회원·공연)을 이 안에서 읽는다. 호출부 트랜잭션이 있으면 합류한다. */
    private <T> T readOnly(Supplier<T> work) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        return tx.execute(status -> work.get());
    }

    private OrderStockPort.ReleaseOutcome release(ReleasePlan plan) {
        Order order = plan.order();
        List<OutboxEvent> events = new ArrayList<>(plan.events());
        if (plan.alarm() != null) {
            events.add(outboxEventPublisher.prepare(OutboxEventType.TICKET_NOTIFICATION, plan.alarm().toEvent(order)));
        }
        OrderStockPort.ReleaseOutcome outcome = orderStockPort.releaseOrder(order, plan.observed(), events);
        if (!outcome.claimed()) {
            log.warn("주문 상태 선점 실패 — 다른 경로가 먼저 변경, orderId={}, {}→{}",
                    order.getOrderId(), plan.observed(), order.getTicketOrderStatus());
        }
        return outcome;
    }

    private static Long ticketDateIdOf(Order order) {
        return order.getTicketDate() != null ? order.getTicketDate().getId() : null;
    }

    // ═══════════════════════════════════════════════════════════════════════

    /**
     * 조건부 UPDATE로 상태를 선점한다. 현재 상태가 {@code from}일 때만 {@code to}로 바뀌고, 그 사이 다른 경로가
     * 먼저 바꿨으면 false. 선점 뒤 도메인 메서드가 같은 상태와 나머지 필드를 다시 설정해 커밋 때 함께 반영된다.
     */
    private boolean claimStatus(Long orderId, TicketOrderStatus from, TicketOrderStatus to) {
        boolean claimed = orderPort.updateStatusIfCurrent(orderId, from, to) == 1;
        if (!claimed) {
            log.warn("주문 상태 선점 실패 — 다른 경로가 먼저 변경, orderId={}, {}→{}", orderId, from, to);
        }
        return claimed;
    }

    private void validateMember(Order order, Long authenticatedMemberId) {
        Long orderMemberId = order.getMember().getId();
        if (!orderMemberId.equals(authenticatedMemberId)) {
            log.warn("회원 불일치 감지 - orderMemberId={}, authenticatedMemberId={}",
                    orderMemberId, authenticatedMemberId);
            throw new TicketException("주문 회원과 요청 회원이 일치하지 않습니다.");
        }
    }

    private void validatePrice(Long amount, Long expectedAmount) {
        if (!amount.equals(expectedAmount)) {
            throw new TicketException(
                    "결제 금액이 일치하지 않습니다. (요청=" + amount + ", 기대=" + expectedAmount + ")");
        }
    }
}

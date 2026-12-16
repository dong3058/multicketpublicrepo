package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.port.PaymentGatewayAvailability;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.event.event.PaymentWebhookReorderSlackEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.payment.dto.WebHookDto;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.AlreadyProcessedOrderException;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.payment.exception.PaymentWebhookVerificationException;
import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.payment.port.PaymentWebhookVerifier;
import com.yeogong.demo.payment.port.PgPayment;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/**
 * PortOne 결제 웹훅(Transaction.Paid / Transaction.Failed / Transaction.Cancelled /
 * Transaction.PartialCancelled)을 검증하고 주문 상태를 동기화하는 전용 서비스.
 *
 * <p>사용자가 직접 호출하는 confirm/cancel({@link PaymentService})과는 진입 경로(서명 검증,
 * Svix 헤더, 비동기 재시도 전제)가 근본적으로 다르므로 별도 서비스로 분리했다. paymentId 조회
 * ({@code resolvePaymentId})는 {@link PaymentService}의 패키지 전용 메서드를 그대로 재사용한다.</p>
 *
 * <p>웹훅은 정상 결과(결제 확정·정상 취소)만 빠르게 반영한다. PENDING 주문의 실패·만료 정리(PortOne 관리자 취소
 * 포함)는 웹훅에서 직접 하지 않고 {@code PendingOrderCancellationService}(딜레이큐·배치)에 맡긴다 — 거기서
 * 관리자 취소를 요청한 뒤 스스로 FAIL을 확정하고(관리자 경로 취소는 웹훅을 보내지 않는다) 결과는 같으며,
 * 처리 시점만 딜레이큐·배치 주기만큼 늦어진다(감수하기로 한 지연).</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentWebhookService {

    private final PaymentService paymentService;
    private final PaymentTransactionService paymentTransactionService;
    private final PaymentGateway paymentClientService;
    private final PaymentWebhookVerifier webhookVerifier;
    private final ObjectMapper objectMapper;
    private final OrderStatusLock orderStatusLock;
    private final PaymentGatewayAvailability portOneAvailabilityGuard;
    private final OrderPort orderPort;
    private final OutboxEventPublisher outboxEventPublisher;

    private static final String WEBHOOK_TYPE_PAID = "Transaction.Paid";
    private static final String WEBHOOK_TYPE_FAILED = "Transaction.Failed";
    private static final String WEBHOOK_TYPE_CANCELLED = "Transaction.Cancelled";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /**
     * PortOne 웹훅을 검증하고 이벤트 유형에 따라 주문 상태를 동기화한다.
     *
     * <p>rawBody를 Jackson으로 파싱해 {@code type} 필드로 분기한다.
     * 서명 검증은 {@link PaymentWebhookVerifier#verify}가 담당하며, 실패 시
     * {@link PaymentWebhookVerificationException}을 던져 컨트롤러에서 400을 반환한다.</p>
     *
     * <ul>
     *   <li>Transaction.Paid           → PENDING 주문을 SUCCESS로 확정 (금액 불일치·탈퇴 회원이면 PENDING으로 두고
     *       PENDING 만료 처리에 위임)</li>
     *   <li>Transaction.Failed         → DB는 바꾸지 않고 Slack 안내만 적재 (PENDING 만료 처리에 위임)</li>
     *   <li>Transaction.Cancelled / Transaction.PartialCancelled → SUCCESS 주문을 CANCEL로 전환 + 재고 복원.
     *       부분 취소도 매수 단위 부분 환불을 별도로 지원하지 않고 전체 취소와 동일하게 처리한다 — 환불
     *       금액은 이미 취소 시점(관람일까지 남은 일수)에 따라 달라지므로 별도의 부분 취소 상태/금액
     *       추적을 두지 않는다.</li>
     * </ul>
     *
     * <p>모든 핸들러는 멱등성을 보장한다. 이미 최종 상태인 주문은 건너뛴다.</p>
     */
    public void handleWebhook(String rawBody, HttpServletRequest request)
            throws PaymentWebhookVerificationException {

        // ── 1. Svix 헤더 추출 ──────────────────────────────────────────────────
        String webhookId        = request.getHeader("webhook-id");
        String webhookTimestamp = request.getHeader("webhook-timestamp");
        String webhookSignature = request.getHeader("webhook-signature");

        // ── 2. 서명 검증 — 실패 시 PaymentWebhookVerificationException 발생 ─────
        webhookVerifier.verify(rawBody, webhookId,webhookSignature, webhookTimestamp);

        // ── 2-1. PortOne 서킷브레이커 사전 체크: 파싱·분기보다 먼저(단, 서명 검증 뒤) ──
        // CLOSED가 아니면 TicketException을 던져 여기서 처리를 끝낸다 — 이 예외는
        // WebhookController의 catch(Exception e) → 500 응답으로 이어져 PortOne이 웹훅을
        // 재시도하게 만든다("서명 검증 실패 → 400(재시도 안 함)"과 구분하기 위해 서명 검증 뒤에 둔다).
        // Transaction.Failed(PortOne 미호출)도 함께 막힌다 — 단순화를 위한 트레이드오프.
        portOneAvailabilityGuard.assertAvailable();

        // ── 3. rawBody 파싱 ────────────────────────────────────────────────────
        WebHookDto webhookDto;
        try {
            webhookDto = objectMapper.readValue(rawBody, WebHookDto.class);
        } catch (JsonProcessingException e) {
            log.error("[Webhook] rawBody 파싱 실패 — body={}, error={}", rawBody, e.getMessage());
            throw new RuntimeException("웹훅 페이로드 파싱 실패", e);
        }

        String type = webhookDto.getType();

        if (webhookDto.getData() == null || webhookDto.getData().getPaymentId() == null) {
            log.warn("[Webhook] data 또는 paymentId 없음 — type={}", type);
            return;
        }

        // ── 4. paymentId → orderId 역조회 ───────────────────────────────────────
        // paymentId는 orderId로부터 역산할 수 없는 불투명 값(PaymentIdGenerator 참고)이라
        // Order.paymentKey로 역조회해야 한다 — Transaction.PartialCancelled도 동일하다
        // (부분 취소별 별도 키를 쓰지 않는다).
        String paymentId = webhookDto.getData().getPaymentId();
        Long orderId = orderPort.findOrderIdByPaymentKey(paymentId).orElse(null);
        if (orderId == null) {
            log.warn("[Webhook] 알 수 없는 paymentId — type={}, paymentId={}", type, paymentId);
            return;
        }

        // ── 5. 이벤트 타입별 라우팅 ──────────────────────────────────────────────
        // 모든 이벤트를 OrderStatusLock(orderId)으로 직렬화 (confirm/cancel/관리자 환불/PENDING 만료와 같은 키)
        // Transaction.PartialCancelled는 Transaction.Cancelled와 동일한 핸들러로 라우팅한다 —
        // 매수 단위 부분 취소를 별도로 다루지 않고, 주문 전체를 CANCEL로 확정하는 기존 로직을 그대로 탄다.

        switch (type) {
            case "Transaction.Paid"             -> withWebhookLock(orderId,
                    () -> handleTransactionPaid(orderId, webhookDto.getTimestamp()));
            case "Transaction.Failed"           -> withWebhookLock(orderId,
                    () -> handleTransactionFailed(orderId, webhookDto.getTimestamp()));
            case "Transaction.Cancelled", "Transaction.PartialCancelled" ->
                    withWebhookLock(orderId, () -> handleTransactionCancelled(orderId, webhookDto.getTimestamp()));
            default -> log.debug("[Webhook] 처리 대상 외 이벤트 타입 건너뜀 — type={}", type);
        }
    }

    /**
     * Paid / Failed / Cancelled(total) 공용 주문 락 래퍼.
     *
     * <p>confirm/cancel/관리자 환불/PENDING 만료와 같은 {@link OrderStatusLock}(orderId)을 잡아 같은 주문의 모든
     * 상태 변경 경로가 서로 순차 처리되도록 한다. 대기 시간을 넘기면 예외로 끝나고 PortOne이 웹훅을 다시 보낸다.</p>
     */
    private void withWebhookLock(Long orderId, Runnable handler) {
        log.debug("[Webhook] 주문 락 획득 시도 — orderId={}", orderId);
        orderStatusLock.runWithLock(orderId, handler);
        log.debug("[Webhook] 주문 락 해제 완료 — orderId={}", orderId);
    }

    /**
     * Transaction.Paid — PENDING 주문을 SUCCESS로 확정한다.
     *
     * <p>PortOne에서 실결제 금액을 조회한 뒤 {@link PaymentTransactionService#confirmSuccess}로
     * DB 기대 금액과 비교·확정한다. 금액 불일치면 DB·PortOne을 건드리지 않고 PENDING으로 둔 채 관리자 Slack
     * 안내만 적재한다.</p>
     *
     * <p>주문 소유 회원이 이미 탈퇴(DELETED)한 상태라면 금액이 일치해도 SUCCESS로 확정하지 않고 PENDING으로 둔다 —
     * 결제 대기 중 탈퇴가 먼저 처리된 케이스.</p>
     *
     * <p>두 경우 모두 PENDING 만료 처리({@code PendingOrderCancellationService})가 PortOne 관리자 취소를 요청한 뒤
     * 직접 FAIL 확정·재고 복원·알림 발행까지 맡는다 — 관리자 경로 취소는 웹훅을 보내지 않는다.</p>
     *
     * <p>멱등성: SUCCESS 이면 건너뜀. {@link AlreadyProcessedOrderException}은
     * {@link PaymentService#confirm}과의 경쟁 조건으로 간주해 정상 처리한다.</p>
     */
    private void handleTransactionPaid(Long orderId, String pgTimestamp) {
        // PortOne 서킷브레이커 체크는 handleWebhook() 진입 시점에 이미 끝났다.
        TicketOrderStatus currentStatus;
        try {
            currentStatus = paymentTransactionService.getOrderStatus(orderId);
        } catch (TicketException e) {
            log.warn("[Webhook-Paid] 주문 조회 실패, 건너뜀 — orderId={}, reason={}", orderId, e.getMessage());
            return;
        }

        switch (currentStatus) {
            case SUCCESS ->
                log.info("[Webhook-Paid] 이미 SUCCESS 처리된 주문 건너뜀 — orderId={}", orderId);
            case FAIL, CANCEL -> verifyPaidAfterFinalized(orderId, currentStatus, pgTimestamp);
            case PENDING -> {
                PgPayment payment;
                try {
                    payment = paymentClientService.getPayment(paymentService.resolvePaymentId(orderId));
                } catch (PaymentRecordNotFoundException e) {
                    log.warn("[Webhook-Paid] PortOne에 결제건이 존재하지 않음 — 건너뜀 — orderId={}, reason={}",
                            orderId, e.getMessage());
                    return;
                }

                if (payment.status() != PgPayment.Status.PAID) {
                    log.error("[Webhook-Paid] PaidPayment가 아닌 상태 수신 — orderId={}, type={}",
                            orderId, payment.pgTypeName());
                    return;
                }

                long paidAmount = payment.totalAmount();
                LocalDateTime paidAt = LocalDateTime.ofInstant(payment.paidAt(), ZoneId.of("Asia/Seoul"));
                // 결제 조회 응답에 결제수단이 함께 실려 오므로(PgPayment.methodLabel), confirm()과 달리
                // 결제수단만 얻으려고 PortOne을 한 번 더 호출할 필요가 없다.
                String paymentMethod = payment.methodLabel();

                // 결제 대기 중 회원이 먼저 탈퇴(DELETED)한 경우 — 뒤늦게 결제가 완료돼도 정상 확정하지 않는다.
                // PENDING으로 두면 만료 처리가 탈퇴 여부와 무관하게 관리자 취소 후 직접 FAIL 확정으로 같은 결과를 낸다.
                if (orderPort.existsByOrderIdAndMemberWithdrawn(orderId, MemberStatus.DELETED)) {
                    log.info("[Webhook-Paid] 이미 탈퇴한 회원의 주문 → PENDING 만료 처리에 위임 — orderId={}", orderId);
                    return;
                }

                // 비 webhook confirm()과 동일한 confirmSuccess 재사용.
                // - authenticatedMemberId=null → 회원 검증 건너뜀 (시스템 호출)
                // - 금액 비교는 confirmSuccess 내부에서 order.paidAmount(할인 후 DB 기록값)와 수행
                // - ...AndNotify: 웹훅이 DB에 아직 반영되지 않은 결제 성공을 확정한 경우라 ACCEPT 알림을 같은 트랜잭션으로
                //   outbox에 적재한다. confirm()이 먼저 SUCCESS로 바꿨으면 AlreadyProcessedOrderException으로 끝나 발행되지 않는다.
                try {
                    paymentTransactionService.confirmSuccessAndNotify(orderId, paidAt, paidAmount, paymentMethod);
                    log.info("[Webhook-Paid] SUCCESS 처리 완료 — orderId={}", orderId);
                } catch (AlreadyProcessedOrderException e) {
                    // confirm()과 동시 처리된 정상 경쟁 조건 → 스킵
                    log.info("[Webhook-Paid] 이미 처리된 주문 건너뜀 (confirm() 경쟁 조건) — orderId={}", orderId);
                } catch (TicketException e) {
                    // 금액 불일치 — PENDING으로 두고 만료 처리(관리자 취소 후 직접 FAIL 확정)에 맡긴다.
                    // 실결제가 남아 있는 건이라 처리 전까지 관리자가 알 수 있도록 Slack에 안내한다. 이 분기는 이미
                    // PENDING에서만 오므로 상태를 다시 조회하지 않는다.
                    log.warn("[Webhook-Paid] 결제 금액 불일치 → PENDING 만료 처리에 위임 — orderId={}, reason={}",
                            orderId, e.getMessage());
                    outboxEventPublisher.publish(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK,
                            new PaymentWebhookReorderSlackEvent(orderId, TicketOrderStatus.PENDING, WEBHOOK_TYPE_PAID,
                                    toSeoulTimestamp(pgTimestamp), LocalDateTime.now(SEOUL)));
                }
            }
            default ->
                log.warn("[Webhook-Paid] 예상치 못한 상태 — orderId={}, status={}", orderId, currentStatus);
        }
    }

    /**
     * FAIL/CANCEL로 이미 확정된 주문에 뒤늦게 Transaction.Paid 웹훅이 도착한 경우 — 웹훅 순서 역전 의심 케이스.
     *
     * <p>단순히 "이미 처리된 주문"으로 건너뛰기 전에 PortOne을 재조회해 실제로 결제가 완료됐는지 확인한다.
     * 실제 결제가 없었다면(재시도/중복 등) 정상이지만, PortOne이 결제 완료를 보고하는데도 우리 DB가
     * FAIL/CANCEL이면 — 이미 재고 복원·환불 등 부수효과가 실행된 뒤라 자동으로 상태를 되돌리는 건 위험하므로
     * 상태를 바꾸지 않고 ERROR 로그와 관리자 Slack 알림으로 수동 확인(정산/환불)을 유도한다.</p>
     */
    private void verifyPaidAfterFinalized(Long orderId, TicketOrderStatus finalizedStatus, String pgTimestamp) {
        PgPayment payment;
        try {
            payment = paymentClientService.getPayment(paymentService.resolvePaymentId(orderId));
        } catch (PaymentRecordNotFoundException e) {
            log.info("[Webhook-Paid] {} 확정 후 뒤늦은 Paid 웹훅 — PortOne에도 결제건 없음, 정상 — orderId={}",
                    finalizedStatus, orderId);
            return;
        }

        if (payment.status() == PgPayment.Status.PAID) {
            log.error("⚠️ [Webhook-Paid] 웹훅 순서 역전 의심 — 주문은 이미 {}로 확정됐으나 PortOne은 실제 결제 완료를 보고함 " +
                            "— orderId={}, paidAmount={} — 수동 확인 필요(정산/환불)",
                    finalizedStatus, orderId, payment.totalAmount());
            // 로그만으로는 수동 확인 대상이 묻히기 쉬워 관리자 Slack에도 알린다. 이 경로는 트랜잭션 밖이라
            // outbox 적재가 단독으로 커밋되고, 적재가 실패하면 예외가 500으로 이어져 PortOne 재전송 때 다시 감지·적재된다.
            outboxEventPublisher.publish(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK,
                    new PaymentWebhookReorderSlackEvent(orderId, finalizedStatus, WEBHOOK_TYPE_PAID,
                            toSeoulTimestamp(pgTimestamp), LocalDateTime.now(SEOUL)));
        } else {
            log.info("[Webhook-Paid] {} 확정 후 뒤늦은 Paid 웹훅 — PortOne 상태도 결제 미완료로 일치, 정상 — orderId={}, portOneType={}",
                    finalizedStatus, orderId, payment.pgTypeName());
        }
    }

    /**
     * PortOne 웹훅 {@code timestamp}(ISO-8601, UTC)를 Asia/Seoul 시각 문자열로 바꾼다.
     *
     * <p>알림의 보조 정보일 뿐이라 형식이 예상과 달라도 예외로 알림 적재를 막지 않고 원본 문자열을 그대로 돌려준다.</p>
     */
    private static String toSeoulTimestamp(String pgTimestamp) {
        if (pgTimestamp == null || pgTimestamp.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.ofInstant(Instant.parse(pgTimestamp), SEOUL).toString();
        } catch (DateTimeParseException e) {
            log.warn("[Webhook-Paid] PortOne timestamp 파싱 실패 — 원본 그대로 알림에 싣는다 — timestamp={}", pgTimestamp);
            return pgTimestamp;
        }
    }

    /**
     * Transaction.Failed — 주문 상태를 바꾸지 않고, PENDING 주문일 때만 관리자 Slack 안내를 적재한다.
     *
     * <p>PENDING 주문의 FAIL 확정은 PENDING 만료 처리({@code PendingOrderCancellationService})가 맡는다 — PortOne에
     * 결제 기록이 없으면 그 자리에서 FAIL로 확정한다. 상태 조회는 알림 표시용이라 PortOne을 호출하지 않는다.</p>
     */
    private void handleTransactionFailed(Long orderId, String pgTimestamp) {
        TicketOrderStatus currentStatus;
        try {
            currentStatus = paymentTransactionService.getOrderStatus(orderId);
        } catch (TicketException e) {
            log.warn("[Webhook-Failed] 주문 조회 실패, 건너뜀 — orderId={}, reason={}", orderId, e.getMessage());
            return;
        }

        // 이미 처리된 주문에 뒤늦게·중복으로 온 Failed 웹훅은 위임할 대상이 없어 알림 없이 끝낸다.
        if (currentStatus != TicketOrderStatus.PENDING) {
            log.info("[Webhook-Failed] 이미 처리된 주문 건너뜀 — orderId={}, status={}", orderId, currentStatus);
            return;
        }

        log.info("[Webhook-Failed] Transaction.Failed 수신 → PENDING 만료 처리에 위임 — orderId={}", orderId);
        outboxEventPublisher.publish(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK,
                new PaymentWebhookReorderSlackEvent(orderId, currentStatus, WEBHOOK_TYPE_FAILED,
                        toSeoulTimestamp(pgTimestamp), LocalDateTime.now(SEOUL)));
    }

    /**
     * Transaction.Cancelled (전체 취소)
     *
     * <p>DB 상태에 따라 분기한다:</p>
     * <ul>
     *   <li>PENDING → 드문 안전망 경로(관리자 자동 취소는 스스로 FAIL을 확정하고 웹훅도 보내지 않는다).
     *       {@code confirmFail}으로 FAIL 처리 + 재고 복원.</li>
     *   <li>SUCCESS / PARTIAL_SUCCESS → 정상 취소 플로우. {@link #handleTransactionPaid}가
     *       PortOne에서 실결제 정보를 조회해 검증하듯, 여기서도 PortOne에서 실제 취소 내역
     *       ({@code CancelledPayment})을 조회해 {@code cancelledAt}·{@code cancelledAmount}를
     *       추출하고 {@code webhookConfirmCancel}로 DB 기대 환불액과 비교·확정한다.</li>
     *   <li>CANCEL → 이미 처리 완료, 건너뜀.</li>
     *   <li>FAIL → DB와 웹훅 신호가 어긋나는 케이스라 {@link #verifyCancelledAfterFailed}로 PortOne을 재조회한다.</li>
     * </ul>
     */
    private void handleTransactionCancelled(Long orderId, String pgTimestamp) {
        // PortOne 서킷브레이커 체크는 handleWebhook() 진입 시점에 이미 끝났다.
        TicketOrderStatus currentStatus;
        try {
            currentStatus = paymentTransactionService.getOrderStatus(orderId);
        } catch (TicketException e) {
            log.warn("[Webhook-Cancelled] 주문 조회 실패, 건너뜀 — orderId={}, reason={}", orderId, e.getMessage());
            return;
        }
        switch (currentStatus) {
            case PENDING -> {
                // 이제는 드문 안전망 경로 — 관리자 경로 취소는 보통 스스로 FAIL을 확정하고 웹훅도 보내지 않는다.
                paymentTransactionService.confirmFailAndNotify(orderId);
                log.info("[Webhook-Cancelled] PENDING→FAIL 처리 완료 — orderId={}", orderId);
            }
            case SUCCESS -> {
                PgPayment payment;
                try {
                    payment = paymentClientService.getPayment(paymentService.resolvePaymentId(orderId));
                } catch (PaymentRecordNotFoundException e) {
                    log.warn("[Webhook-Cancelled] PortOne에 결제건이 존재하지 않음 — 건너뜀 — orderId={}, reason={}",
                            orderId, e.getMessage());
                    return;
                }

                // PortOne SDK에서 CancelledPayment(전체 취소)와 PartialCancelledPayment(부분 취소)는
                // 서로 상속 관계가 아닌 별개의 형제 타입이라 둘 다 명시적으로 인식해야 한다.
                Instant cancelledAtInstant;
                long cancelledAmount;
                if (payment.isCancelled()) {
                    cancelledAtInstant = payment.cancelledAt();
                    cancelledAmount = payment.cancelledAmount();
                } else {
                    log.error("[Webhook-Cancelled] CancelledPayment/PartialCancelledPayment가 아닌 상태 수신 — orderId={}, type={}",
                            orderId, payment.pgTypeName());
                    return;
                }

                LocalDateTime cancelledAt = LocalDateTime.ofInstant(cancelledAtInstant, ZoneId.of("Asia/Seoul"));

                paymentTransactionService.webhookConfirmCancelAndNotify(orderId, cancelledAt, cancelledAmount);
                log.info("[Webhook-Cancelled] CANCEL 처리 완료 — orderId={}", orderId);
            }
            case CANCEL ->
                log.info("[Webhook-Cancelled] 이미 처리된 주문 건너뜀 — orderId={}, status={}", orderId, currentStatus);
            case FAIL -> verifyCancelledAfterFailed(orderId, pgTimestamp);
            default ->
                log.warn("[Webhook-Cancelled] 예상치 못한 상태 — orderId={}, status={}", orderId, currentStatus);
        }
    }

    /**
     * FAIL로 확정된 주문에 Transaction.Cancelled 웹훅이 도착한 경우 — DB는 결제 실패로 아는데 PortOne은 취소를 보고하는
     * 불일치 의심 케이스. {@link #verifyPaidAfterFinalized}와 같은 이유로 상태는 바꾸지 않고 PortOne 재조회 결과만 보고
     * 실제 취소 내역이 있으면 ERROR 로그와 관리자 Slack 알림으로 수동 확인을 유도한다.
     */
    private void verifyCancelledAfterFailed(Long orderId, String pgTimestamp) {
        PgPayment payment;
        try {
            payment = paymentClientService.getPayment(paymentService.resolvePaymentId(orderId));
        } catch (PaymentRecordNotFoundException e) {
            log.info("[Webhook-Cancelled] FAIL 확정 후 Cancelled 웹훅 — PortOne에도 결제건 없음, 정상 — orderId={}", orderId);
            return;
        }

        if (payment.isCancelled()) {
            log.error("⚠️ [Webhook-Cancelled] 상태 불일치 의심 — 주문은 FAIL로 확정됐으나 PortOne은 결제 취소를 보고함 " +
                            "— orderId={}, cancelledAmount={} — 수동 확인 필요(정산/환불)",
                    orderId, payment.cancelledAmount());
            // 트랜잭션 밖이라 outbox 적재가 단독으로 커밋되고, 실패하면 500 → PortOne 재전송 때 다시 감지·적재된다.
            outboxEventPublisher.publish(OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK,
                    new PaymentWebhookReorderSlackEvent(orderId, TicketOrderStatus.FAIL, WEBHOOK_TYPE_CANCELLED,
                            toSeoulTimestamp(pgTimestamp), LocalDateTime.now(SEOUL)));
        } else {
            log.info("[Webhook-Cancelled] FAIL 확정 후 Cancelled 웹훅 — PortOne도 취소 미보고, 정상 — orderId={}, portOneType={}",
                    orderId, payment.pgTypeName());
        }
    }
}

package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.port.PaymentGatewayAvailability;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.payment.dto.AdminOrderRefundRequest;
import com.yeogong.demo.payment.dto.CancelAmountPreview;
import com.yeogong.demo.payment.dto.CancelAmountPreviewResponse;
import com.yeogong.demo.payment.dto.CashReceiptUrlResponse;
import com.yeogong.demo.payment.dto.PaymentCancelRequest;
import com.yeogong.demo.payment.dto.PaymentCancelResponse;
import com.yeogong.demo.payment.dto.PaymentConfirmRequest;
import com.yeogong.demo.payment.dto.PaymentConfirmResponse;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.AlreadyProcessedOrderException;
import com.yeogong.demo.payment.exception.PaymentAlreadyCancelledException;
import com.yeogong.demo.payment.exception.PaymentClientException;
import com.yeogong.demo.payment.exception.PaymentNotPaidException;
import com.yeogong.demo.payment.exception.PaymentRecordNotFoundException;
import com.yeogong.demo.payment.exception.PgProviderFailureException;
import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.payment.port.PgPayment;
import com.yeogong.demo.ticket.port.TicketOrderCache;
import com.yeogong.demo.ticket.exception.TicketException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentService {

    private final PaymentTransactionService paymentTransactionService;
    private final TicketOrderCache ticketOrderCacheService;
    private final MemberService memberService;
    private final PaymentGateway paymentClientService;
    private final PaymentMethodResolutionService paymentMethodResolutionService;
    private final PaymentGatewayAvailability portOneAvailabilityGuard;
    private final OrderPort orderPort;
    private final OrderStatusLock orderStatusLock;

    /**
     * PortOne 결제 검증 후 주문을 확정한다.
     *
     * <p>요청의 paymentId로 orderId를 먼저 찾은 뒤 {@link OrderStatusLock}(orderId)을 잡는다 — 웹훅·관리자 환불·
     * PENDING 만료와 같은 키라 같은 주문의 상태 변경이 모두 순차 처리된다.</p>
     *
     * <p>동일 paymentId에 대한 중복 confirm 요청은 PortOne
     * <a href="https://developers.portone.io/opi/ko/integration/start/v2/checkout?v=v2#3-%EA%B2%B0%EC%A0%9C-%EC%99%84%EB%A3%8C-%EC%B2%98%EB%A6%AC-%EB%B8%8C%EB%9D%BC%EC%9A%B0%EC%A0%80">브라우저 SDK</a>와
     * <a href="https://developers.portone.io/api/rest-v2/payment?v=v2#post%20%2Fpayments%2F%7BpaymentId%7D%2Fconfirm">confirmPayment API</a>
     * 양쪽에서 이미 한 번 막아준다 — 아래 Redis 토큰(§1)/DB 상태(§2) 재확인은 우리 서버 쪽에서 두는
     * 추가 방어선이다.</p>
     *
     * <p>확정에 실패한 주문(fail 판단이 애매한 타임아웃 등)을 confirm 안에서 끝까지 재시도·복구하지
     * 않는다 — 이 메서드는 보수적으로 한 프로세스 안에서 결제 검증과 DB 기록만 처리하고, 그 외 애매한
     * 케이스는 클라이언트에 에러로 돌려준 뒤 PENDING 만료 배치({@code PendingOrderCancellationService})가
     * 주기적으로 캐치해 정리하도록 위임한다.</p>
     */
    public PaymentConfirmResponse confirm(PaymentConfirmRequest request) {

        // ── -1. PortOne 서킷브레이커 사전 체크: 다른 어떤 로직보다 먼저 ───────────
        // 실패하면 락도 잡지 않고, 소유권 검증·Redis 토큰 소비·DB 조회도 전혀 실행되지 않는다.
        portOneAvailabilityGuard.assertAvailable();

        String paymentId = request.getPaymentId();
        Long orderId = orderPort.findOrderIdByPaymentKey(paymentId)
                .orElseThrow(() -> new TicketException("결제건을 찾을 수 없습니다. paymentId=" + paymentId));

        return orderStatusLock.executeWithLock(orderId, () -> confirmLocked(request, paymentId, orderId));
    }

    /** {@link #confirm}의 본문 — 주문 락을 잡은 상태에서 실행한다. */
    private PaymentConfirmResponse confirmLocked(PaymentConfirmRequest request, String paymentId, Long orderId) {

        // ── 0. 소유권 선검증: 부수효과(Redis 토큰 소비) 전에 가장 먼저 확인 ────────
        // paymentId는 불투명(opaque) UUID 값이라 추측하기 어렵지만, 다른 경로로 유출된 값을
        // 다른 사용자가 넘겨올 가능성에 대비해 소유권 확인을 여전히 토큰 소비보다 먼저 한다.
        // 순서가 바뀌면, 로그인한 임의 사용자가 남의 paymentId로 confirm을 먼저 호출해
        // (자신은 실패하더라도) 실제 소유자의 구매 토큰만 지워버릴 수 있다.
        Member authenticatedMember = memberService.securityMemberRead();
        paymentTransactionService.assertOwnership(orderId, authenticatedMember.getId());

        // ── 1. Redis 세션 토큰 체크: 만료 및 중복 confirm 차단 ──────────────────
        // 구매 성공 시 발급된 토큰(TTL 10분)을 원자적 GET+DEL로 소비한다.
        // 토큰이 없으면 이미 처리됐거나 세션이 만료된 것으로 간주해 즉시 차단한다.
        if (!ticketOrderCacheService.checkAndDeletePurchaseToken(paymentId)) {
            log.warn("구매 토큰 없음 — 세션 만료 또는 중복 confirm 시도, orderId={}", orderId);
            throw new TicketException("이미 처리된 주문이거나 결제 세션이 만료되었습니다.");
        }

        // ── 2. DB 상태 2차 방어: 주문 락 안에서 PENDING 재확인 ──────────────────
        // Redis 토큰 소비 후 짧은 사이에 웹훅이 상태를 바꾼 경우를 방어한다.
        TicketOrderStatus currentStatus = paymentTransactionService.getOrderStatus(orderId);
        if (currentStatus != TicketOrderStatus.PENDING) {
            log.warn("DB 상태 불일치 — Redis 토큰은 있었으나 PENDING 아님, orderId={}, status={}", orderId, currentStatus);
            throw new TicketException("이미 처리된 주문입니다. 현재 상태: " + currentStatus);
        }

        // ── 2-1. 탈퇴 회원 방어: PortOne 결제 확정(자금 캡처) 전에 최종 차단 ─────
        // 주문 생성 후 결제 대기 중 회원이 탈퇴(DELETED)했을 수 있다 — 탈퇴 제약은 SUCCESS
        // 주문만 체크하므로(MemberWithdrawalEligibilityService) PENDING 주문은 막지 않는다.
        // handleTransactionPaid(웹훅 경로)는 이미 이 체크가 있지만, 사용자가 직접 호출하는
        // 이 경로에는 없어 탈퇴 회원이 결제를 그대로 완료시킬 수 있었다 — 여기서도 동일하게 막는다.
        // 아직 PortOne confirmPayment(자금 캡처) 호출 전이라 실제 결제가 이뤄지지 않으므로
        // 취소 호출 없이 즉시 실패 처리하면 된다 — 주문은 PENDING으로 남아 PendingOrderBatch가
        // PortOne 미승인(READY) 건으로 정리한다.
        if (orderPort.existsByOrderIdAndMemberWithdrawn(orderId, MemberStatus.DELETED)) {
            log.warn("탈퇴한 회원의 주문 confirm 시도 차단 — orderId={}", orderId);
            throw new TicketException("탈퇴한 회원은 결제를 완료할 수 없습니다.");
        }

        // ── 3. PortOne 결제 확정 API ─────────────────────────────────────────
        // paymentId는 위에서 findOrderIdByPaymentKey로 이미 검증된 값(= Order.paymentKey)이라
        // DB를 다시 조회하지 않고 그대로 PortOne 호출에 사용한다.
        java.time.Instant confirmedPaidAt;
        try {
            confirmedPaidAt = paymentClientService.confirmPayment(
                    paymentId, request.getPaymentToken(), request.getAmount());
        } catch (PaymentRecordNotFoundException e) {
            log.warn("결제 확정 실패 - PortOne에 결제건 없음 — orderId={}, reason={}", orderId, e.getMessage());
            throw new TicketException("결제건을 찾을 수 없습니다.");
        }

        LocalDateTime paidAtKst = LocalDateTime.ofInstant(confirmedPaidAt, ZoneId.of("Asia/Seoul"));

        // confirmPayment() 응답(ConfirmedPaymentSummary)에는 결제수단이
        // 없어서(pgTxId/paidAt만 있음) 별도로 한 번 더 조회한다. 부가 정보라 실패해도 null로
        // 넘어갈 뿐 결제 확정 자체를 막지 않는다.
        String paymentMethod = paymentMethodResolutionService.resolveLabel(paymentId);

        // ── 3. 금액 검증 → DB SUCCESS 처리 ──────────────────────────────────────
        // confirmSuccess 내부에서 request.getAmount()를 order.paidAmount(할인 후 금액)와 비교한다.
        try {
            Order order = paymentTransactionService.confirmSuccessAndMail(
                        orderId, authenticatedMember.getId(), paidAtKst, request.getAmount(), paymentMethod);
            log.info("결제 SUCCESS - orderId={}", orderId);

            return new PaymentConfirmResponse(order.getPaymentKey(), TicketOrderStatus.SUCCESS,
                    order.getOrderId(), order.getPaidAmount(), order.resolveDiscountAmount());

        } catch (TicketException e) {
            log.warn("결제 검증 예외 → FAIL 처리 - orderId={}, reason={}", orderId, e.getMessage());
        }

        // ── 4. 금액 불일치 → PortOne 자동 취소 + DB FAIL ────────────────────────
        cancelPaymentByAdmin(orderId, request.getAmount());
        // 관리자 자동 취소는 웹훅을 보내지 않으므로 여기서 직접 FAIL을 확정한다.
        try {
            paymentTransactionService.confirmFailAndNotify(orderId);
        } catch (AlreadyProcessedOrderException e) {
            // 다른 경로(PENDING 만료 처리 등)가 먼저 확정한 경쟁 조건 — 결과는 같으므로 FAIL 응답을 그대로 돌려준다.
            log.info("이미 처리된 주문 — FAIL 확정 건너뜀, orderId={}", orderId);
        }
        log.info("결제 FAIL - orderId={}", orderId);
        // 실제 결제가 완결되지 않았으므로 금액은 0으로 내려간다.
        return new PaymentConfirmResponse(paymentId, TicketOrderStatus.FAIL, orderId, 0L, 0L);
    }

    /**
     * confirm FAIL 시 전액 취소를 PortOne에 요청한다. 호출부는 {@link #confirm}의 금액 불일치 분기 하나이며,
     * 관리자 경로 취소는 웹훅을 보내지 않으므로 FAIL 확정은 호출부가 직접 한다.
     * PortOne 서킷브레이커 체크는 호출부(confirm)가 이미 메서드 진입 시점에 끝낸 상태라 여기서 다시 하지 않는다.
     */
    void cancelPaymentByAdmin(Long orderId, Long amount) {
        try {
            paymentClientService.cancelPaymentByAdmin(resolvePaymentId(orderId), amount);
            log.info("PortOne 자동 취소 완료 - orderId={}", orderId);
        } catch (PaymentRecordNotFoundException e) {
            log.warn("⚠️ PortOne에 결제건이 존재하지 않아 취소 불가 — orderId={}, reason={}", orderId, e.getMessage());
            throw new TicketException("결제 취소 실패 - 결제건을 찾을 수 없습니다.");
        } catch (PaymentAlreadyCancelledException e) {
            // 이미 취소된 결제건 — 다른 경로가 먼저 같은 결제를 취소한 경우다. 원하는 최종 상태
            // (취소 완료)에 이미 도달해 있으므로 실패로 취급하지 않고 조용히 넘어간다(재시도 루프 방지).
            log.info("PortOne 취소 중복 요청 — 이미 취소된 결제건이라 무시 - orderId={}, reason={}",
                    orderId, e.getMessage());
        } catch (PaymentNotPaidException e) {
            // 이 메서드의 호출 지점(confirm 금액불일치)은 PortOne이 이미 결제 승인(PAID)을
            // 완료했다고 알려온 직후라 정상적으로는 발생하지 않아야 한다. 그럼에도
            // 아직 승인 전(READY)이라는 응답을 받았다면 confirm과 실제 PortOne 상태가
            // 어긋난 것이므로, 조용히 넘기지 않고 에러로 알려 수동 확인이 이어지게 한다.
            log.error("⚠️ PortOne 자동 취소 실패 — 아직 승인되지 않은 결제(PAID 아님), 상태 불일치 의심 - orderId={}, reason={}",
                    orderId, e.getMessage());
            throw new TicketException("결제 시도중 실패가 발생했습니다.");
        } catch (PaymentClientException e) {
            log.error("⚠️ PortOne 자동 취소 실패 — 수동 확인 필요 - orderId={}, reason={}",
                    orderId, e.getMessage());
            throw new TicketException("결제 취소중 에러발생 ");
        } catch (PgProviderFailureException e) {
            // PaymentClientException의 형제 타입이라 위 분기에 걸리지 않는다 — 따로 잡지 않으면 원인 로그 없이 새나간다.
            log.error("⚠️ PortOne 자동 취소 실패 — PG사 오류, 수동 확인 필요 - orderId={}, reason={}",
                    orderId, e.getMessage());
            throw new TicketException("결제 취소중 PG사 오류가 발생했습니다.");
        }
    }

    /**
     * orderId로 PortOne paymentId(Order.paymentKey)를 조회한다 — PaymentClientService 호출 직전에 사용.
     *
     * <p>패키지 전용(default) 가시성 — 같은 {@code payment.service} 패키지의
     * {@link PaymentWebhookService}도 이 메서드를 재사용한다.</p>
     */
    String resolvePaymentId(Long orderId) {
        return orderPort.findPaymentKeyByOrderId(orderId)
                .orElseThrow(() -> new TicketException("결제 식별자를 찾을 수 없습니다. orderId=" + orderId));
    }

    /**
     * 소비자가 직접 취소를 진행하기 전, 지금 취소하면 얼마가 환불되는지 미리 계산해 Redis에
     * 캐싱해둔다({@code order:cancel:{paymentId}}, TTL {@value TicketOrderCacheService#CANCEL_PREVIEW_TTL_MINUTES}분).
     *
     * <p>결제 확인(confirm) 플로우가 구매 성공 시 발급한 세션 토큰을 confirm 시점에 GET+DEL로 소비하는 것과
     * 대칭으로, 취소 진행 플로우도 이 GET 조회 시점에 계산한 예상 취소 금액을 실제 취소 처리
     * ({@link #cancelPayment})가 그대로 소비하게 한다 — 취소 처리 시점에 다시 계산하지 않으므로, 조회
     * 화면에 노출한 금액과 실제 처리되는 금액이 항상 일치한다.</p>
     *
     * <p>소비자가 직접 취소를 요청하는 이 API 단계에서만 쓰인다 — 관리자 환불(adminCancelPayment)은
     * 이 캐시를 거치지 않고 취소 처리 시점에 직접 재계산한다.</p>
     *
     * <p>캐싱되는 값에는 조회한 회원({@code authenticatedMember.getId()})도 함께 담긴다 — 실제 취소
     * 처리({@link #cancelPayment})가 이 값을 소비할 때 지금 요청을 보낸 회원과 일치하는지 재확인한다.
     * 취소 가능 여부(티켓 미수령 + 공연 시작 전)는
     * {@link PaymentTransactionService#calculateExpectedCancelAmount}가 내부적으로 호출하는
     * {@link PaymentTransactionService#assertCancellable}에서 검증한다 — 이미 티켓을 수령했거나 공연이
     * 시작된 주문은 이 조회 단계에서부터 예외가 발생한다.</p>
     */
    @Transactional(readOnly = true)
    public CancelAmountPreviewResponse previewCancelAmount(String paymentId) {
        Long orderId = orderPort.findOrderIdByPaymentKey(paymentId)
                .orElseThrow(() -> new TicketException("결제건을 찾을 수 없습니다. paymentId=" + paymentId));

        Member authenticatedMember = memberService.securityMemberRead();
        CancelAmountPreview preview =
                paymentTransactionService.calculateExpectedCancelAmount(orderId, authenticatedMember.getId());

        ticketOrderCacheService.setCancelPreview(paymentId, preview);

        log.info("취소 예상 금액 조회 및 캐싱 완료 - orderId={}, preview={}", orderId, preview);
        // 취소 수수료/환불 수단/환불 처리 예상 기간/취소 가능 마감 시각 — 조회 화면 보강(task.md, "취소
        // 예상 금액 조회 응답에 누락된 값" 항목). cancelFeeAmount는 별도 정률 수수료가 있는 게 아니라
        // 환불 정책상 공제되는 금액(잔액-예상환불액) 그대로다. refundMethod/expectedRefundPeriod는
        // RefundPeriodGuideResolver 참고.
        long cancelFeeAmount = preview.currentCancelableAmount() - preview.expectedRefundAmount();
        // cancelValidUntil(취소 유효시각) = 지금(조회 시점) + TTL — cancelableUntil(공연 시작 시각,
        // 훨씬 먼 미래일 수 있음)과는 별개 개념이다. validForMinutes(분 단위 duration)를 클라이언트가
        // 직접 "지금+N분"으로 환산하지 않아도 되도록 절대 시각으로 미리 계산해 함께 내려준다 — Redis
        // TTL이 실제로 소비되는 기준 시점과 초 단위 이하로 어긋날 수 있으나(이 계산과 setCancelPreview
        // 호출 사이의 짧은 간극), 표시용 안내로는 문제되지 않는다.
        LocalDateTime cancelValidUntil = LocalDateTime.now().plusMinutes(TicketOrderCache.CANCEL_PREVIEW_TTL_MINUTES);
        return new CancelAmountPreviewResponse(
                paymentId, preview.expectedRefundAmount(), preview.currentCancelableAmount(),
                TicketOrderCache.CANCEL_PREVIEW_TTL_MINUTES, cancelFeeAmount,
                preview.paymentMethod(), RefundPeriodGuideResolver.describe(preview.paymentMethod()),
                preview.cancelableUntil(), cancelValidUntil);
    }

    /**
     * 취소 금액이 실결제 금액을 초과하지 않는지 사전 검증 후 PortOne 취소 API를 호출하고
     * 주문을 CANCEL처리한다.
     *
     * <p>이 메서드 자체에는 트랜잭션을 걸지 않는다 — 예전엔 전체가 하나의 @Transactional이라 PortOne
     * 재조회·취소(외부 HTTP)를 기다리는 동안 DB 커넥션을 붙잡고 있었다. 지금은 DB 없이 판단 가능한 검증
     * (서킷브레이커, SecurityContext 회원)을 먼저 끝내고, 조회성 검증은 각자 짧은 readOnly 트랜잭션
     * ({@link PaymentTransactionService#assertUserCancellable} — 상태 확인과 취소 가능 검증을 한 번에),
     * 실제 DB 쓰기는 {@link PaymentTransactionService#confirmCancel} 하나의 트랜잭션으로만 묶는다. 조회 검증과
     * confirmCancel 사이의 동시 변경은 {@link OrderStatusLock}(orderId 단위 락)과 confirmCancel 안의
     * 조건부 상태 UPDATE가 막는다.</p>
     *
     * PortOne 취소 API는 취소 가능 잔액(currentCancelableAmount)을 함께 넘기면 그 속성을 바탕으로
     * 멱등성을 지킬 수 있다고 함 — 다만 지금은 그 값을 클라이언트 요청이 아니라 Redis 캐시(아래 문단)에서
     * 가져와 넘긴다.
     *
     * <p>PortOne 취소 API가 성공 응답을 반환하면 — confirm()이 PortOne 확정 응답을 받은 그 자리에서
     * DB를 SUCCESS로 확정하는 것과 대칭으로 — 그 자리에서 바로 {@link PaymentTransactionService#confirmCancel}을
     * 호출해 DB를 CANCEL로 확정한다. 혹시 confirmCancel 트랜잭션이 도중에 실패해도(예: 동시 웹훅으로
     * 상태가 먼저 바뀐 경우) PortOne 쪽 취소는 이미 끝났으므로, 뒤이어 도착하는 {@code Transaction.Cancelled}
     * 웹훅(PaymentWebhookService#handleTransactionCancelled)이 그 상태를 재확인해 최종적으로 보정한다 —
     * 이미 CANCEL/FAIL로 끝난 주문은 웹훅이 멱등하게 건너뛴다.
     *
     * 단, 무료 주문(취소 금액 0)은 애초에 PortOne 결제 자체가 없었으므로 PortOne 취소 API를 호출하지
     * 않고 {@link PaymentTransactionService#confirmCancel}을 바로 호출해 즉시 확정한다.
     *
     * <p>SUCCESS 주문 취소는 {@link #previewCancelAmount}로 미리 조회·캐싱해둔 예상 취소 금액을
     * Redis에서 소비(GET+DEL)해 그대로 쓴다 — {@link PaymentCancelRequest}에는 애초에 amount/
     * currentCancelableAmount 필드 자체가 없다. 캐시가 없으면(미조회 또는 TTL 만료) 먼저 조회
     * API를 호출하라는 예외를 던진다. 캐시를 소비한 뒤에는 그 캐시가 지금 요청을 보낸 회원의
     * 조회 결과가 맞는지도 재확인한다.</p>
     *
     * <p>SUCCESS 상태가 아닌 주문(PENDING 포함)은 전부 이 API로 취소할 수 없다 — 한때
     * PENDING 주문도 사용자가 직접 포기(취소)할 수 있도록 {@code PendingOrderCancellationService}에
     * 위임했으나, 이후 "소비자가 직접 취소할 수 있는 건 SUCCESS 처리된 주문뿐"으로 롤백됐다. PENDING
     * 주문 정리는 다시 전적으로 서버 주도 경로(Redis 지연 큐 메인 경로 + 안전망 배치, §6)에만 맡긴다 —
     * 아직 결제가 확정되지 않은 시도를 고객이 스스로 취소 요청할 방법은 이 API에는 없다(예매 내역
     * 목록 조회에서 PENDING을 보는 것 자체는 계속 가능하다 — 취소만 막혔다).</p>
     */
    public PaymentCancelResponse cancelPayment(PaymentCancelRequest request) {

        // ── -1. DB 없이 판단 가능한 검증 선실행 ──────────────────────────────────
        // PortOne 서킷브레이커 사전 체크: 무료 주문(0원 취소, §3)은 실제로는 PortOne을 호출하지
        // 않지만, 요청 시점에는 금액을 아직 모르므로 일단 보수적으로 함께 막는다 — 단순화를 위한 트레이드오프.
        portOneAvailabilityGuard.assertAvailable();
        // SecurityContext에서 읽을 뿐 DB를 조회하지 않으므로 주문 조회보다 앞에서 확보한다.
        Member authenticatedMember = memberService.securityMemberRead();

        String paymentId = request.getPaymentId();
        Long orderId = orderPort.findOrderIdByPaymentKey(paymentId)
                .orElseThrow(() -> new TicketException("결제건을 찾을 수 없습니다. paymentId=" + paymentId));

        return orderStatusLock.executeWithLock(orderId,
                () -> cancelPaymentLocked(request, authenticatedMember, paymentId, orderId));
    }

    /** {@link #cancelPayment}의 본문 — 주문 락을 잡은 상태에서 실행한다. */
    private PaymentCancelResponse cancelPaymentLocked(PaymentCancelRequest request, Member authenticatedMember,
                                                      String paymentId, Long orderId) {

        // ── 1. 상태 가드: SUCCESS만 정상 취소 허용 ──────────────────────────────
        // PENDING: 아직 결제가 확정되지 않은 주문 — 고객이 직접 취소를 요청할 수 없다(한때
        //          PendingOrderCancellationService에 위임해 허용했으나 롤백됨). 정리는 서버 주도
        //          경로(Redis 지연 큐 메인 경로 + 안전망 배치, §6)에만 맡긴다.
        // FAIL: 이미 실패로 종결된 주문 — 취소할 결제 자체가 없다.
        // CANCEL도 SUCCESS가 아니므로 여기서 함께 걸러진다 — "이미 취소됨"에 대한 명시적 멱등성
        // 확인은 실제 취소 요청 직전(§4)에서 PortOne 재조회로 별도 처리한다(우리 DB가 아닌
        // PortOne을 기준으로 최종 확인 — 웹훅 반영 지연 등으로 우리 DB와 PortOne 상태가
        // 잠시 어긋나 있을 수 있어서다).
        // 상태 확인은 아래 2단계 사전 검증과 함께 assertUserCancellable 한 트랜잭션에서 한다.

        // ── 2. 사전 검증 + 취소 예상 금액 캐시 소비 ──────────────────────────────
        // 캐시 소비(GET+DEL)는 DB 검증을 통과한 뒤에 한다 — 앞에서 소비하면 검증 실패 시 고객이
        // 취소 예상 금액 조회부터 다시 해야 한다.
        paymentTransactionService.assertUserCancellable(orderId, authenticatedMember.getId());

        // previewCancelAmount(GET) 시점에 캐싱해둔 예상 취소 금액을 그대로 소비한다 — 취소 처리
        // 시점에 다시 계산하지 않는다. 캐시가 없으면(미조회 또는 TTL 만료) 클라이언트가
        // 먼저 취소 예상 금액 조회 API를 호출하도록 안내한다. PaymentCancelRequest에는 애초에
        // amount/currentCancelableAmount 필드 자체가 없다 — 소비자 직접 취소는 이 캐시가 유일한 금액
        // 근거이므로 요청 바디로 받을 이유가 없다(관리자 환불은 AdminOrderRefundRequest의 amount를 쓴다).
        CancelAmountPreview preview = ticketOrderCacheService.getAndDeleteCancelPreview(paymentId)
                .orElseThrow(() -> new TicketException(
                        "취소 예상 금액 조회가 필요합니다. 취소 예상 금액 조회 API를 먼저 호출한 뒤 다시 시도해주세요."));

        // 캐싱 당시(GET 조회 시점)의 회원과 지금 취소를 요청한 회원이 같은지 Redis 값 자체로 재확인한다
        // — assertCancellable의 DB 기반 소유권 검증과는 별개로, "이 캐시가 지금 요청을
        // 보낸 바로 그 회원의 조회 결과가 맞는지"를 캐시된 값 기준으로 한 번 더 검증한다.
        if (!preview.memberId().equals(authenticatedMember.getId())) {
            log.warn("취소 예상 금액 조회 시점 회원과 취소 요청 회원이 일치하지 않음 — orderId={}, " +
                            "조회회원={}, 요청회원={}",
                    orderId, preview.memberId(), authenticatedMember.getId());
            throw new TicketException("취소 예상 금액을 조회한 회원과 취소를 요청한 회원이 일치하지 않습니다.");
        }

        // ── 3. 무료 주문 또는 취소 기한 경과로 환불액이 0원인 경우 — PortOne 호출 없이 즉시 취소 처리 ──
        if (preview.expectedRefundAmount() == 0L) {
            LocalDateTime cancelledAt = LocalDateTime.now();
            paymentTransactionService.confirmCancel(orderId, cancelledAt, preview.expectedRefundAmount());
            log.info("무료 주문 즉시 취소 완료 - orderId={}", orderId);
            return buildCancelResponse(paymentId, TicketOrderStatus.CANCEL, preview, cancelledAt);
        }

        // ── 4. PortOne 취소 요청 직전 재조회 — PortOne 기준으로 이미 취소됐는지 최종 확인 ──
        // 우리 DB가 아니라 PortOne을 소스 오브 트루스로 재확인한다 — 웹훅 반영 지연 등으로
        // DB 상태(§1)와 PortOne 실제 상태가 잠시 어긋나 있을 수 있기 때문이다.
        // paymentId는 위에서 findOrderIdByPaymentKey로 이미 검증된 값이라 다시 조회하지 않는다.
        PgPayment existingPayment;
        try {
            existingPayment = paymentClientService.getPayment(paymentId);
        } catch (PaymentRecordNotFoundException e) {
            log.warn("결제 취소 실패 - PortOne에 결제건 없음 — orderId={}, reason={}", orderId, e.getMessage());
            throw new TicketException("결제건을 찾을 수 없습니다.");
        }
        // CancelledPayment(전체 취소)와 PartialCancelledPayment(부분 취소)는 서로 상속 관계가 아닌
        // 별개의 형제 타입이라 둘 다 명시적으로 확인해야 한다.
        if (existingPayment.isCancelled()) {
            log.warn("PortOne 기준 이미 취소된 결제 재요청 차단 — orderId={}", orderId);
            throw new TicketException("이미 취소된 주문입니다.");
        }

        // ── 5. PortOne 취소 API ──────────────────────────────────────────────────
        try {
            paymentClientService.cancelPayment(
                    request, preview.expectedRefundAmount(), preview.currentCancelableAmount(),
                    authenticatedMember.getEmail(), paymentId);
        } catch (PaymentRecordNotFoundException e) {
            log.warn("결제 취소 실패 - PortOne에 결제건 없음 — orderId={}, reason={}", orderId, e.getMessage());
            throw new TicketException("결제건을 찾을 수 없습니다.");
        } catch (PgProviderFailureException e) {
            log.error("⚠️ 결제 취소 실패 — PG사 오류, 수동 확인 필요 - orderId={}, reason={}", orderId, e.getMessage());
            throw new TicketException("결제 취소중 PG사 오류가 발생했습니다.");
        }

        // ── 6. PortOne 취소 성공 → confirmCancel 트랜잭션으로 즉시 DB CANCEL 확정 ──────
        // 여기서 실패해도(재고 복원 쿼리 오류 등) 뒤이어 오는 Transaction.Cancelled 웹훅이 보정한다.
        LocalDateTime cancelledAt = LocalDateTime.now();
        paymentTransactionService.confirmCancel(orderId, cancelledAt, preview.expectedRefundAmount());

        TicketOrderStatus responseStatus = TicketOrderStatus.CANCEL;

        log.info("결제 취소 완료 - orderId={}, status={}", orderId, responseStatus);
        return buildCancelResponse(paymentId, responseStatus, preview, cancelledAt);
    }

    /**
     * 소비자 직접 취소({@link #cancelPayment})의 완료 응답을 조립한다 — 취소 완료 화면에 쓸 값
     * (task.md, "취소 완료 응답에 누락된 값" 항목)을 previewCancelAmount(GET) 시점에 캐싱해 둔
     * {@link CancelAmountPreview}에서 그대로 가져온다(재계산하지 않는다 — task.md 1~3번과 동일한
     * "조회 시점 값을 그대로 반영" 철학). {@link #adminCancelPayment}는 이 캐시를 거치지 않으므로
     * (task.md 4번) 이 헬퍼를 쓰지 않고 자체적으로 조립한다.
     */
    private PaymentCancelResponse buildCancelResponse(String paymentId, TicketOrderStatus status,
                                                        CancelAmountPreview preview, LocalDateTime cancelledAt) {
        long cancelFeeAmount = preview.currentCancelableAmount() - preview.expectedRefundAmount();
        return new PaymentCancelResponse(paymentId, status, preview.expectedRefundAmount(), cancelFeeAmount,
                preview.paymentMethod(), RefundPeriodGuideResolver.describe(preview.paymentMethod()), cancelledAt);
    }

    /**
     * 관리자 콘솔에서 특정 회원의 주문을 대신 환불(SUCCESS→CANCEL) 처리한다.
     *
     * <p>{@link #cancelPayment}와 흐름은 거의 같다 — 차이는 두 가지뿐이다: (1) 소유권 검증을
     * {@code authenticatedMember}가 아니라 이미 orderId로 특정된 주문의 소유 회원 본인으로 수행한다
     * (호출부가 이미 관리자 화면에서 특정 회원의 주문만 골라 orderId를 넘겨준다는 전제이므로, 이
     * 검증은 사실상 {@link PaymentTransactionService#validateForCancel}의 나머지 로직 —
     * 구매 로그 존재·환불 정책 금액 일치 — 를 재사용하기 위한 것이다), (2) PortOne 취소 요청자가
     * {@code CancelRequester.Customer}가 아니라 {@code CancelRequester.Admin}이고 취소 사유도
     * 관리자가 입력한 값을 그대로 쓴다. DB 확정도 {@link #cancelPayment}와 동일하게 PortOne 취소
     * 성공 직후 {@link PaymentTransactionService#confirmCancel} 트랜잭션으로 즉시 처리하고, 실패 시에는
     * 이어지는 {@code Transaction.Cancelled} 웹훅이 보정한다.</p>
     *
     * <p>트랜잭션 경계도 {@link #cancelPayment}와 같다 — 메서드 자체엔 트랜잭션을 걸지 않고, DB 없이
     * 판단 가능한 검증(서킷브레이커, SecurityContext 관리자)을 먼저 끝낸 뒤 조회 검증은 짧은 readOnly
     * 트랜잭션, PortOne 재조회·취소는 트랜잭션 밖, DB 쓰기는 confirmCancel 하나로만 묶는다. 주문은
     * {@code findByIdWithMember}로 회원까지 함께 읽는다 — 트랜잭션 밖에서 detached Order의 LAZY
     * member에 접근하지 않도록.</p>
     *
     * <p>{@link PaymentTransactionService#validateForCancel}은 PENDING만 명시적으로 막을 뿐
     * FAIL/CANCEL은 걸러내지 않으므로(§1 SUCCESS 가드는 {@link #cancelPayment}가 그 앞단에서 직접
     * 수행한다), 여기서도 동일하게 SUCCESS 상태인지 먼저 확인한다.</p>
     */
    public PaymentCancelResponse adminCancelPayment(Long orderId, AdminOrderRefundRequest request) {
        return orderStatusLock.executeWithLock(orderId, () -> adminCancelPaymentLocked(orderId, request));
    }

    /** {@link #adminCancelPayment}의 본문 — 주문 락을 잡은 상태에서 실행한다. */
    private PaymentCancelResponse adminCancelPaymentLocked(Long orderId, AdminOrderRefundRequest request) {

        // ── DB 없이 판단 가능한 검증 선실행 ──────────────────────────────────────
        portOneAvailabilityGuard.assertAvailable();
        Member admin = memberService.securityMemberRead();

        // ── 조회 검증 (각자 짧은 readOnly 트랜잭션) ─────────────────────────────
        Order order = orderPort.findByIdWithMember(orderId)
                .orElseThrow(() -> new TicketException("주문을 찾을 수 없습니다: " + orderId));
        String paymentId = order.getPaymentKey();

        if (order.getTicketOrderStatus() != TicketOrderStatus.SUCCESS) {
            log.warn("SUCCESS 상태가 아닌 주문의 관리자 환불 요청 차단 — orderId={}, status={}",
                    orderId, order.getTicketOrderStatus());
            throw new TicketException("결제 확인이 완료된 주문만 환불할 수 있습니다. 현재 상태: " + order.getTicketOrderStatus());
        }

        paymentTransactionService.validateForCancel(
                orderId, order.getMember().getId(), request.getAmount());

        // 취소 전 잔액을 미리 잡아둔다 — confirmCancel()이 order.paidAmount를 그 자리에서 감액하므로,
        // 그 뒤에 읽으면 이미 줄어든 값이 된다.
        Long currentCancelableAmount = order.getPaidAmount();
        String refundMethod = order.getPaymentMethod();
        String expectedRefundPeriod = RefundPeriodGuideResolver.describe(refundMethod);

        if (request.getAmount() == 0L) {
            LocalDateTime cancelledAt = LocalDateTime.now();
            paymentTransactionService.confirmCancel(orderId, cancelledAt, 0L);
            log.info("관리자 환불 - 0원 처리 즉시 취소 완료 - orderId={}", orderId);
            return new PaymentCancelResponse(paymentId, TicketOrderStatus.CANCEL, 0L, currentCancelableAmount,
                    refundMethod, expectedRefundPeriod, cancelledAt);
        }

        // ── PortOne 재조회·취소 (트랜잭션 밖) ───────────────────────────────────
        PgPayment existingPayment;
        try {
            existingPayment = paymentClientService.getPayment(paymentId);
        } catch (PaymentRecordNotFoundException e) {
            log.warn("관리자 환불 실패 - PortOne에 결제건 없음 — orderId={}, reason={}", orderId, e.getMessage());
            throw new TicketException("결제건을 찾을 수 없습니다.");
        }
        if (existingPayment.isCancelled()) {
            log.warn("PortOne 기준 이미 취소된 결제 재요청 차단 — orderId={}", orderId);
            throw new TicketException("이미 취소된 주문입니다.");
        }

        PaymentCancelRequest cancelRequest = PaymentCancelRequest.builder()
                .paymentId(paymentId)
                .taxFreeAmount(request.getTaxFreeAmount())
                .vatAmount(request.getVatAmount())
                .reason(request.getReason())
                .promotionDiscountRetainOption(request.getPromotionDiscountRetainOption())
                .cancelPaymentBodyRefundAccount(request.getCancelPaymentBodyRefundAccount())
                .build();

        try {
            paymentClientService.cancelPaymentAsAdmin(
                    cancelRequest, request.getAmount(), currentCancelableAmount, admin.getEmail(), paymentId);
        } catch (PaymentRecordNotFoundException e) {
            log.warn("관리자 환불 실패 - PortOne에 결제건 없음 — orderId={}, reason={}", orderId, e.getMessage());
            throw new TicketException("결제건을 찾을 수 없습니다.");
        } catch (PgProviderFailureException e) {
            log.error("⚠️ 관리자 환불 실패 — PG사 오류, 수동 확인 필요 - orderId={}, reason={}", orderId, e.getMessage());
            throw new TicketException("결제 취소중 PG사 오류가 발생했습니다.");
        }

        // PortOne 취소 성공 → confirmCancel 트랜잭션으로 즉시 DB CANCEL 확정(§cancelPayment와 동일한 이유).
        LocalDateTime cancelledAt = LocalDateTime.now();
        paymentTransactionService.confirmCancel(orderId, cancelledAt, request.getAmount());

        log.info("관리자 환불 요청 완료 - orderId={}, adminEmail={}", orderId, admin.getEmail());
        long cancelFeeAmount = currentCancelableAmount - request.getAmount();
        return new PaymentCancelResponse(paymentId, TicketOrderStatus.CANCEL, request.getAmount(), cancelFeeAmount,
                refundMethod, expectedRefundPeriod, cancelledAt);
    }

    /**
     * 주문의 결제 내역(getPayment)에 포함된 receiptUrl을 반환한다.
     * https://developers.portone.io/api/rest-v2/payment?v=v2#get%20%2Fpayments%2F%7BpaymentId%7D
     *
     * <p>receiptUrl은 PortOne의 PaidPayment/CancelledPayment/PartialCancelledPayment에만
     * 존재한다(현금영수증이 발급되는 케이스). 그 외 상태(READY/PENDING/FAILED 등)이거나 현금 결제가
     * 아니라 receiptUrl 자체가 없는 경우엔 "없습니다"로 처리한다.</p>
     *
     * <p>메서드 전체에 트랜잭션을 걸지 않는다 — DB 작업은 소유권 확인({@code existsByPaymentKeyAndMember_Id})
     * 단건 조회뿐이고 그 쿼리는 Spring Data 리포지토리 기본 readOnly 트랜잭션으로 끝난다. 예전엔 메서드
     * 전체가 readOnly 트랜잭션이라 뒤이은 PortOne 조회(외부 HTTP)를 기다리는 동안에도 DB 커넥션을 붙잡고 있었다.</p>
     */
    public CashReceiptUrlResponse getCashReceiptUrl(String paymentId) {
        Member authenticatedMember = memberService.securityMemberRead();
        if (!orderPort.existsByPaymentKeyAndMember_Id(paymentId, authenticatedMember.getId())) {
            throw new TicketException("본인 주문만 조회할 수 있습니다. paymentId=" + paymentId);
        }

        PgPayment payment;
        try {
            payment = paymentClientService.getPayment(paymentId);
        } catch (PaymentRecordNotFoundException e) {
            log.warn("현금영수증 조회 실패 - PortOne에 결제건 없음 — paymentId={}, reason={}", paymentId, e.getMessage());
            throw new TicketException("결제건을 찾을 수 없습니다. paymentId=" + paymentId);
        }

        String receiptUrl = extractReceiptUrl(payment);
        if (receiptUrl == null) {
            throw new TicketException("현금영수증이 없습니다. paymentId=" + paymentId);
        }

        return new CashReceiptUrlResponse(paymentId, receiptUrl);
    }

    private String extractReceiptUrl(PgPayment payment) {
        return payment.receiptUrl();
    }
}

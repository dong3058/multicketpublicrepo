package com.yeogong.demo.payment.service;

import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.port.OrderStockPort;
import com.yeogong.demo.payment.port.OrderStockPort.ReleaseOutcome;
import com.yeogong.demo.outbox.OutboxEvent;
import org.springframework.transaction.PlatformTransactionManager;
import com.yeogong.demo.event.event.TicketMailEvent;
import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.payment.dto.PaymentCancelResult;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.AlreadyProcessedOrderException;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link PaymentTransactionService}의 알림 발행 — 결제 실패 확정과 웹훅이 먼저 잡은 결제완료→취소만
 * (그리고 웹훅이 먼저 잡은 결제 성공) TICKET_NOTIFICATION을 outbox에 적재하고, 사용자 confirm·우리 쪽 취소 같은
 * 정상 절차는 발행하지 않는다. 대응하는 DB 처리 자체(재고 복원,
 * 상태 전이 등)는 {@link PaymentTransactionServiceCancelTest}에서 이미 검증하므로, 여기서는
 * "새로 추가된 outbox 발행"에 집중한다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentTransactionServiceNotifyTest {

    @Mock private OrderPort orderPort;
    @Mock private OrderStockPort orderStockPort;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private TicketPurchaseLogPort ticketPurchaseLogPort;
    @Mock private OrderStatusTransitionService orderStatusTransitionService;
    @Mock private OutboxEventPublisher outboxEventPublisher;

    @InjectMocks
    private PaymentTransactionService paymentTransactionService;

    private static final Long ORDER_ID = 1L;
    private static final String PAYMENT_KEY = "payment-key-test";
    private static final Long PERFORMANCE_ID = 42L;
    private static final Long MEMBER_ID = 99L;

    private Order order;
    private final Map<OutboxEvent, Object> preparedPayloads = new IdentityHashMap<>();
    private final List<OutboxEvent> writtenEvents = new ArrayList<>();
    private boolean releaseClaims = true;
    private Member member;

    @BeforeEach
    void setUp() {
        member = mock(Member.class);
        when(member.getId()).thenReturn(MEMBER_ID);
        when(member.acceptsOrderNotification()).thenReturn(true);
        Performance performance = mock(Performance.class);
        when(performance.getId()).thenReturn(PERFORMANCE_ID);

        order = new Order();
        ReflectionTestUtils.setField(order, "member", member);
        ReflectionTestUtils.setField(order, "performance", performance);
        ReflectionTestUtils.setField(order, "paymentKey", PAYMENT_KEY);
        ReflectionTestUtils.setField(order, "paidAmount", 10_000L);

        when(orderPort.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderPort.findByOrderIdAndTicketOrderStatus(ORDER_ID, TicketOrderStatus.PENDING))
                .thenReturn(Optional.of(order));
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(ORDER_ID)).thenReturn(List.of());
        // 재고를 되돌리는 경로는 outbox 행을 발행기(prepare)로 만들어 주문·재고와 같은 문장(releaseOrder)으로 쓴다 —
        // 선점에 성공한 문장에 실려 간 행만 "적재됨"으로 센다.
        when(outboxEventPublisher.prepare(any(), any())).thenAnswer(inv -> {
            OutboxEvent event = OutboxEvent.builder().eventType(inv.getArgument(0)).build();
            preparedPayloads.put(event, inv.getArgument(1));
            return event;
        });
        when(orderStockPort.releaseOrder(any(), any(), anyList())).thenAnswer(inv -> {
            if (!releaseClaims) {
                return new ReleaseOutcome(false, 0L, false);
            }
            writtenEvents.addAll(inv.getArgument(2));
            return new ReleaseOutcome(true, 0L, true);
        });
        // 조건부 상태 UPDATE — 기본은 선점 성공(1행)
        when(orderPort.updateStatusIfCurrent(eq(ORDER_ID), any(), any())).thenReturn(1);

        TicketDate ticketDate = mock(TicketDate.class);
        when(ticketDate.getId()).thenReturn(5L);
        ReflectionTestUtils.setField(order, "ticketDate", ticketDate);
    }

    /** 적재된 outbox payload — 발행기로 바로 쓴 것(publish)과 쓰기 문장에 실려 간 것(prepare → releaseOrder) 모두. */
    private List<Object> queued(OutboxEventType type) {
        Stream<Object> published = mockingDetails(outboxEventPublisher).getInvocations().stream()
                .filter(inv -> inv.getMethod().getName().equals("publish"))
                .filter(inv -> inv.getArgument(0) == type)
                .map(inv -> inv.getArgument(1));
        Stream<Object> written = writtenEvents.stream()
                .filter(event -> event.getEventType() == type)
                .map(preparedPayloads::get);
        return Stream.concat(published, written).toList();
    }

    private AlarmNotificationEvent capturePublishedEvent() {
        List<Object> events = queued(OutboxEventType.TICKET_NOTIFICATION);
        assertThat(events).hasSize(1);
        return (AlarmNotificationEvent) events.get(0);
    }

    private void assertNothingQueued() {
        assertThat(queued(OutboxEventType.TICKET_NOTIFICATION)).isEmpty();
        assertThat(queued(OutboxEventType.TICKET_MAIL)).isEmpty();
    }

    @Test
    @DisplayName("confirmFailAndNotify — PAYMENT_FAIL 타입으로 outbox에 발행한다")
    void confirmFailAndNotify_publishesPaymentFailEvent() {
        ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);

        paymentTransactionService.confirmFailAndNotify(ORDER_ID);

        AlarmNotificationEvent event = capturePublishedEvent();
        assertThat(event.subject()).isEqualTo("결제 실패");
    }

    @Test
    @DisplayName("webhookConfirmCancelAndNotify — MEMBER_CANCEL 타입으로 outbox에 발행한다")
    void webhookConfirmCancelAndNotify_publishesMemberCancelEvent() {
        ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);

        paymentTransactionService.webhookConfirmCancelAndNotify(ORDER_ID, LocalDateTime.now(), 10_000L);

        AlarmNotificationEvent event = capturePublishedEvent();
        assertThat(event.subject()).isEqualTo("환불");
    }

    @Nested
    @DisplayName("batchFailIfPending")
    class BatchFailIfPendingTests {

        @Test
        @DisplayName("PENDING 주문이 있으면 PAYMENT_FAIL 타입으로 outbox에 발행하고 전액 환불로 기록한다")
        void pendingOrderExists_publishesPaymentFailEventWithFullRefund() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);

            Optional<PaymentCancelResult> result = paymentTransactionService.batchFailIfPending(ORDER_ID);

            assertThat(result).isPresent();
            assertThat(order.getTicketOrderStatus()).isEqualTo(TicketOrderStatus.FAIL);
            assertThat(order.getPaidAmount()).isZero();
            assertThat(order.getCancelAmount()).isEqualTo(10_000L);
            AlarmNotificationEvent event = capturePublishedEvent();
            assertThat(event.subject()).isEqualTo("결제 실패");
            assertThat(event.sourceType()).isEqualTo(com.yeogong.demo.alarm.AlarmSourceType.ORDER);
            assertThat(event.sourceId()).isEqualTo(order.getOrderId());
            assertThat(event.recipientMemberId()).isEqualTo(MEMBER_ID);
        }

        @Test
        @DisplayName("이미 처리된 주문(PENDING 아님)이면 outbox를 발행하지 않는다")
        void alreadyProcessed_doesNotPublish() {
            when(orderPort.findByOrderIdAndTicketOrderStatus(ORDER_ID, TicketOrderStatus.PENDING))
                    .thenReturn(Optional.empty());

            Optional<PaymentCancelResult> result = paymentTransactionService.batchFailIfPending(ORDER_ID);

            assertThat(result).isEmpty();
            assertNothingQueued();
        }

        @Test
        @DisplayName("PENDING으로 읽었지만 다른 경로가 먼저 바꿔 선점이 0행이면(문장이 재고 복원·적재를 안 함) 빈 값")
        void statusClaimedByOtherPath_skipsRestoreAndPublish() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);
            releaseClaims = false;

            Optional<PaymentCancelResult> result = paymentTransactionService.batchFailIfPending(ORDER_ID);

            assertThat(result).isEmpty();
            assertNothingQueued();
        }
    }

    @Test
    @DisplayName("confirmSuccessAndNotify(웹훅이 먼저 잡은 결제 성공) — ACCEPT 타입으로 outbox에 발행한다")
    void confirmSuccessAndNotify_publishesAcceptEvent() {
        ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);

        paymentTransactionService.confirmSuccessAndNotify(ORDER_ID, LocalDateTime.now(), 10_000L, "카드");

        AlarmNotificationEvent event = capturePublishedEvent();
        assertThat(event.subject()).isEqualTo("구매 완료");
    }

    @Test
    @DisplayName("confirmSuccessAndNotify — confirm()이 먼저 SUCCESS로 바꿔 조건부 UPDATE가 0행이면 예외, 알림 발행 없음")
    void confirmSuccessAndNotify_alreadyConfirmed_throwsWithoutPublish() {
        ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);
        when(orderPort.updateStatusIfCurrent(ORDER_ID, TicketOrderStatus.PENDING, TicketOrderStatus.SUCCESS))
                .thenReturn(0);

        assertThatThrownBy(() ->
                paymentTransactionService.confirmSuccessAndNotify(ORDER_ID, LocalDateTime.now(), 10_000L, "카드"))
                .isInstanceOf(AlreadyProcessedOrderException.class);
        assertNothingQueued();
    }

    @Test
    @DisplayName("confirmSuccess(사용자 confirm 정상 절차) — 알림을 발행하지 않는다")
    void confirmSuccess_doesNotPublish() {
        ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);

        paymentTransactionService.confirmSuccess(ORDER_ID, null, LocalDateTime.now(), 10_000L, "카드");

        assertNothingQueued();
    }

    @Test
    @DisplayName("confirmCancel(사용자·관리자 취소 정상 절차) — 알림을 발행하지 않는다")
    void confirmCancel_doesNotPublish() {
        ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);

        paymentTransactionService.confirmCancel(ORDER_ID, LocalDateTime.now(), 10_000L);

        assertNothingQueued();
    }

    @Nested
    @DisplayName("예매 안내 메일(TICKET_MAIL) — 정상 절차(confirm·confirmCancel)에서 이메일 수신 동의 회원에게만 적재")
    class TicketMailTests {

        private Member mailMember;

        @BeforeEach
        void setUpMailMember() {
            mailMember = mock(Member.class);
            when(mailMember.getId()).thenReturn(MEMBER_ID);
            when(mailMember.getEmail()).thenReturn("buyer@test.com");
            when(mailMember.getNickName()).thenReturn("관객");
            when(mailMember.getEmailNotificationEnabled()).thenReturn(true);
            ReflectionTestUtils.setField(order, "member", mailMember);
            when(order.getPerformance().getTitle()).thenReturn("테스트 공연");
            ReflectionTestUtils.setField(order, "enableDate", LocalDateTime.now().plusDays(10));
            // enableDate가 있으면 환불액 계산이 예매 직후 유예 판단에 createDate를 쓴다 — persist를 거치지 않은 order라
            // @PrePersist가 채워 주지 않으므로 직접 넣는다.
            ReflectionTestUtils.setField(order, "createDate", LocalDateTime.now().minusDays(1));
        }

        private TicketMailEvent captureMailEvent() {
            List<Object> mails = queued(OutboxEventType.TICKET_MAIL);
            assertThat(mails).hasSize(1);
            return (TicketMailEvent) mails.get(0);
        }

        @Test
        @DisplayName("confirmSuccessAndMail — 결제액을 담은 예매 성공 메일을 적재한다")
        void confirmSuccessAndMail_publishesSuccessMail() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);

            paymentTransactionService.confirmSuccessAndMail(ORDER_ID, MEMBER_ID, LocalDateTime.now(), 10_000L, "카드");

            TicketMailEvent event = captureMailEvent();
            assertThat(event.mailType()).isEqualTo(EmailType.TICKET_PAYMENT_SUCCESS);
            assertThat(event.email()).isEqualTo("buyer@test.com");
            assertThat(event.performanceTitle()).isEqualTo("테스트 공연");
            assertThat(event.amount()).isEqualTo(10_000L);
        }

        @Test
        @DisplayName("confirmCancel — 환불액을 담은 취소 메일을 적재한다")
        void confirmCancel_publishesCancelMail() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);

            paymentTransactionService.confirmCancel(ORDER_ID, LocalDateTime.now(), 8_000L);

            TicketMailEvent event = captureMailEvent();
            assertThat(event.mailType()).isEqualTo(EmailType.TICKET_CANCEL);
            assertThat(event.amount()).isEqualTo(8_000L);
        }

        /** 메일 상세 표용 필드를 채운 주문 — 구매 로그 2건(10,000원×2매, 5,000원×1매), 할인 1,500원, 예매자 기록. */
        private void prepareMailDetail(List<TicketPurChaseLog> logs) {
            ReflectionTestUtils.setField(order, "orderId", ORDER_ID);
            ReflectionTestUtils.setField(order, "cancelAmount", 0L);
            order.recordBuyerInfo("예매자", null, "buyer@test.com", "010-1111-2222");
            order.recordDiscountAmount(1_500L);
            when(order.getPerformance().getVenue_name()).thenReturn("테스트 극장");
            when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(ORDER_ID)).thenReturn(logs);
        }

        private List<TicketPurChaseLog> purchaseLogs() {
            TicketPurChaseLog adult = TicketPurChaseLog.builder()
                    .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(2L).build();
            TicketPurChaseLog child = TicketPurChaseLog.builder()
                    .order(order).unitPrice(5_000L).ticketType(TicketType.NORMAL).count(1L).build();
            return List.of(adult, child);
        }

        @Test
        @DisplayName("confirmSuccessAndMail — 예매번호·예매자·공연장·매수·상품 금액·결제수단·결제 시각을 메일 payload에 담는다")
        void confirmSuccessAndMail_mapsDetailFields() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);
            prepareMailDetail(purchaseLogs());
            LocalDateTime paidAt = LocalDateTime.of(2026, 12, 1, 14, 30);

            paymentTransactionService.confirmSuccessAndMail(ORDER_ID, MEMBER_ID, paidAt, 10_000L, "카드");

            TicketMailEvent event = captureMailEvent();
            assertThat(event.reservationNumber()).isEqualTo(PAYMENT_KEY);
            assertThat(event.buyerName()).isEqualTo("예매자");
            assertThat(event.venueName()).isEqualTo("테스트 극장");
            assertThat(event.ticketCount()).isEqualTo(3L);
            assertThat(event.originalAmount()).isEqualTo(25_000L); // 10,000×2 + 5,000×1
            assertThat(event.discountAmount()).isEqualTo(1_500L);
            assertThat(event.paidAmount()).isEqualTo(10_000L);
            assertThat(event.paymentMethod()).isEqualTo("카드");
            assertThat(event.occurredAt()).isEqualTo(paidAt);
        }

        @Test
        @DisplayName("confirmCancel — 매수·상품 금액은 count가 아니라 originalCount로 세고, 취소 시각·취소 전 결제액을 담는다")
        void confirmCancel_mapsDetailFieldsFromOriginalCount() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);
            List<TicketPurChaseLog> logs = purchaseLogs();
            logs.forEach(purchaseLog -> purchaseLog.updateCount(0L)); // 취소로 count가 지워진 상태여도 originalCount는 그대로
            prepareMailDetail(logs);
            LocalDateTime cancelledAt = LocalDateTime.of(2026, 12, 2, 9, 15);

            paymentTransactionService.confirmCancel(ORDER_ID, cancelledAt, 8_000L);

            TicketMailEvent event = captureMailEvent();
            assertThat(event.amount()).isEqualTo(8_000L);
            assertThat(event.ticketCount()).isEqualTo(3L);
            assertThat(event.originalAmount()).isEqualTo(25_000L);
            assertThat(event.paidAmount()).isEqualTo(10_000L); // 취소 전 실제 결제액
            assertThat(event.occurredAt()).isEqualTo(cancelledAt);
            assertThat(event.reservationNumber()).isEqualTo(PAYMENT_KEY);
        }

        @Test
        @DisplayName("할인명은 구매 로그의 할인 스냅샷을 로그 순서대로 이어 담는다")
        void discountName_joinedFromPurchaseLogs() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);
            List<TicketPurChaseLog> logs = purchaseLogs();
            logs.get(0).recordDiscount(discount("학생", DiscountType.PERCENT, "5"), 1_000L);
            logs.get(1).recordDiscount(discount("조기 예매", DiscountType.FIXED, "500"), 500L);
            prepareMailDetail(logs);

            paymentTransactionService.confirmCancel(ORDER_ID, LocalDateTime.now(), 8_000L);

            assertThat(captureMailEvent().discountName()).isEqualTo("학생, 조기 예매");
        }

        @Test
        @DisplayName("할인 없는 주문의 메일 — 할인명은 null이다")
        void discountName_withoutDiscount_null() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);
            prepareMailDetail(purchaseLogs());

            paymentTransactionService.confirmCancel(ORDER_ID, LocalDateTime.now(), 8_000L);

            assertThat(captureMailEvent().discountName()).isNull();
        }

        private Discount discount(String name, DiscountType type, String value) {
            return Discount.builder().discountName(name).discountType(type).discountValue(value).build();
        }

        @Test
        @DisplayName("이메일 알림 수신을 끈 회원은 메일을 적재하지 않는다")
        void emailNotificationDisabled_doesNotPublish() {
            when(mailMember.getEmailNotificationEnabled()).thenReturn(false);
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);

            paymentTransactionService.confirmCancel(ORDER_ID, LocalDateTime.now(), 8_000L);

            assertThat(queued(OutboxEventType.TICKET_MAIL)).isEmpty();
        }

        @Test
        @DisplayName("웹훅이 먼저 잡은 성공·취소(...AndNotify)는 메일을 적재하지 않는다")
        void webhookPaths_doNotPublishMail() {
            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.PENDING);
            paymentTransactionService.confirmSuccessAndNotify(ORDER_ID, LocalDateTime.now(), 10_000L, "카드");

            ReflectionTestUtils.setField(order, "ticketOrderStatus", TicketOrderStatus.SUCCESS);
            paymentTransactionService.webhookConfirmCancelAndNotify(ORDER_ID, LocalDateTime.now(), 10_000L);

            assertThat(queued(OutboxEventType.TICKET_MAIL)).isEmpty();
        }
    }
}

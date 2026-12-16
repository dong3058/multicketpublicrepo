package com.yeogong.demo.alarm;

import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.performance.Performance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link TicketAlarm} — 주문 알림의 수신자 거르기와 제목·본문 문구. 금액은 주문 엔티티의 결제·환불 금액에서 정해진다.
 * 회원·공연은 이 레코드가 읽기만 하는 연관이라 mock으로 두고, 금액이 담긴 주문은 실제 엔티티를 쓴다.
 */
@DisplayName("TicketAlarm — 주문 알림 수신자·문구")
class TicketAlarmTest {

    private static final Long MEMBER_ID = 99L;
    private static final Long ORDER_ID = 345L;

    private Order order(boolean acceptsNotification, String title, Long paid, Long cancelled) {
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(MEMBER_ID);
        when(member.acceptsOrderNotification()).thenReturn(acceptsNotification);
        Performance performance = mock(Performance.class);
        when(performance.getTitle()).thenReturn(title);

        Order order = new Order();
        ReflectionTestUtils.setField(order, "orderId", ORDER_ID);
        ReflectionTestUtils.setField(order, "member", member);
        ReflectionTestUtils.setField(order, "performance", performance);
        ReflectionTestUtils.setField(order, "paidAmount", paid);
        ReflectionTestUtils.setField(order, "cancelAmount", cancelled);
        return order;
    }

    @Test
    @DisplayName("주문 알림 수신을 끈 회원이면 비어 있다 — outbox에도 적재하지 않는다")
    void notificationDisabled_empty() {
        assertThat(TicketAlarm.of(order(false, "위키드", 10_000L, 0L), TicketAlarmKind.ACCEPT)).isEmpty();
    }

    @Test
    @DisplayName("구매 완료 — 제목은 '공연명 구매 완료', 본문은 결제액(결제+이후 환불액 합)과 출처 주문 id")
    void accept_subjectAndBody() {
        Order order = order(true, "위키드", 40_000L, 15_000L);

        Optional<TicketAlarm> alarm = TicketAlarm.of(order, TicketAlarmKind.ACCEPT);
        AlarmNotificationEvent event = alarm.orElseThrow().toEvent(order);

        assertThat(event).isEqualTo(new AlarmNotificationEvent(
                MEMBER_ID, "위키드 구매 완료", "55,000원이 결제되었습니다", AlarmSourceType.ORDER, ORDER_ID));
        assertThat(event.isComplete()).isTrue();
    }

    @Test
    @DisplayName("환불 — 본문은 환불 금액(cancelAmount)")
    void memberCancel_refundAmount() {
        Order order = order(true, "위키드", 0L, 55_000L);

        AlarmNotificationEvent event = TicketAlarm.of(order, TicketAlarmKind.MEMBER_CANCEL).orElseThrow().toEvent(order);

        assertThat(event.subject()).isEqualTo("위키드 환불");
        assertThat(event.body()).isEqualTo("55,000원이 환불되었습니다");
    }

    @Test
    @DisplayName("결제 실패 — 결제·환불 금액이 모두 0이면 '결제된 금액이 없습니다'")
    void paymentFail_noAmount() {
        Order order = order(true, "위키드", 0L, 0L);

        AlarmNotificationEvent event = TicketAlarm.of(order, TicketAlarmKind.PAYMENT_FAIL).orElseThrow().toEvent(order);

        assertThat(event.subject()).isEqualTo("위키드 결제 실패");
        assertThat(event.body()).isEqualTo("결제된 금액이 없습니다");
    }

    @Test
    @DisplayName("결제 실패 — 결제대기 취소로 전액이 환불액에 남았으면 환불 문구")
    void paymentFail_pendingCancelRefund() {
        Order order = order(true, "위키드", 0L, 30_000L);

        AlarmNotificationEvent event = TicketAlarm.of(order, TicketAlarmKind.PAYMENT_FAIL).orElseThrow().toEvent(order);

        assertThat(event.body()).isEqualTo("30,000원이 환불되었습니다");
    }

    @Test
    @DisplayName("금액이 null이면 0으로 보고, 공연명이 없으면 제목은 동작만 쓴다")
    void nullAmountsAndTitle() {
        Order order = order(true, null, null, null);
        ReflectionTestUtils.setField(order, "performance", null);

        AlarmNotificationEvent event = TicketAlarm.of(order, TicketAlarmKind.ACCEPT).orElseThrow().toEvent(order);

        assertThat(event.subject()).isEqualTo("구매 완료");
        assertThat(event.body()).isEqualTo("0원이 결제되었습니다");
    }

    @Test
    @DisplayName("isComplete — 수신자·제목·본문·출처 중 하나라도 없으면(옛 payload) false")
    void isComplete_falseForLegacyPayload() {
        assertThat(new AlarmNotificationEvent(null, "s", "b", AlarmSourceType.ORDER, 1L).isComplete()).isFalse();
        assertThat(new AlarmNotificationEvent(1L, null, "b", AlarmSourceType.ORDER, 1L).isComplete()).isFalse();
        assertThat(new AlarmNotificationEvent(1L, "s", "b", null, 1L).isComplete()).isFalse();
        assertThat(new AlarmNotificationEvent(1L, "s", "b", AlarmSourceType.ORDER, null).isComplete()).isFalse();
    }
}

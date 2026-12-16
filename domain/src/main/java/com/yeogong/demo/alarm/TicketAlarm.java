package com.yeogong.demo.alarm;

import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;

import java.util.Optional;

/**
 * 주문 알림 한 건의 수신자와 문구 재료. 수신자·공연명은 주문의 지연 로딩 연관에서 읽어야 해서 읽기 트랜잭션 안에서 만들고,
 * 금액이 들어가는 본문은 주문 상태를 바꾼 뒤({@link #toEvent}) 만든다 — 환불·실패 금액은 도메인 메서드가 정하기 때문이다.
 */
public record TicketAlarm(Long recipientMemberId, String performanceTitle, TicketAlarmKind kind) {

    /**
     * 주문 관련 알림 수신을 끈 회원이나 이미 탈퇴해 member 행이 없는 회원이면 비어 있다 — 받지 않을 알림은 outbox에도 적재하지 않는다.
     */
    public static Optional<TicketAlarm> of(Order order, TicketAlarmKind kind) {
        return MemberFallback.resolve(order.getMember())
                .filter(Member::acceptsOrderNotification)
                .map(member -> new TicketAlarm(member.getId(),
                        order.getPerformance() != null ? order.getPerformance().getTitle() : null, kind));
    }

    /**
     * 구매 금액은 이후 취소돼도 {@code paidAmount + cancelAmount}로 보존되므로 그 합을 쓰고, 환불 금액은 {@code cancelAmount}를
     * 쓴다. 결제 실패는 PortOne 실패면 두 금액이 모두 0, 결제대기 취소면 전액이 {@code cancelAmount}로 남는다.
     */
    public AlarmNotificationEvent toEvent(Order order) {
        long paid = order.getPaidAmount() == null ? 0L : order.getPaidAmount();
        long cancelled = order.getCancelAmount() == null ? 0L : order.getCancelAmount();
        String action = switch (kind) {
            case ACCEPT -> "구매 완료";
            case MEMBER_CANCEL -> "환불";
            case PAYMENT_FAIL -> "결제 실패";
        };
        String body = switch (kind) {
            case ACCEPT -> won(paid + cancelled) + "이 결제되었습니다";
            case MEMBER_CANCEL -> won(cancelled) + "이 환불되었습니다";
            case PAYMENT_FAIL -> cancelled > 0 ? won(cancelled) + "이 환불되었습니다" : "결제된 금액이 없습니다";
        };
        String subject = performanceTitle == null ? action : performanceTitle + " " + action;
        return new AlarmNotificationEvent(recipientMemberId, subject, body, AlarmSourceType.ORDER, order.getOrderId());
    }

    private static String won(long amount) {
        return String.format("%,d원", amount);
    }
}

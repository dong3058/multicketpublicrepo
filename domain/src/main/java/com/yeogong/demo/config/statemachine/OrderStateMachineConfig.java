package com.yeogong.demo.config.statemachine;

import com.yeogong.demo.payment.entity.OrderEvent;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import org.springframework.context.annotation.Configuration;
import org.springframework.statemachine.config.EnableStateMachineFactory;
import org.springframework.statemachine.config.EnumStateMachineConfigurerAdapter;
import org.springframework.statemachine.config.builders.StateMachineStateConfigurer;
import org.springframework.statemachine.config.builders.StateMachineTransitionConfigurer;

import java.util.EnumSet;

/**
 * 주문 결제 상태({@link TicketOrderStatus}) 전이 규칙을 정의한다. 실제 규칙 표는
 * {@code docs/MEMBER_STATUS_FSM.md}의 Order 섹션 참고.
 *
 * <pre>
 *  PENDING --CONFIRM_SUCCESS--> SUCCESS
 *  PENDING --CONFIRM_FAIL-->    FAIL
 *  SUCCESS --CANCEL-->          CANCEL
 * </pre>
 *
 * FAIL·CANCEL은 종료 상태다. PENDING에서의 확정 전 취소는 CANCEL이 아니라 CONFIRM_FAIL로 처리하는
 * 기존 설계를 그대로 따르므로 PENDING→CANCEL 전이는 의도적으로 정의하지 않는다.
 *
 * <p>재고 복원·환불액 계산 등 실제 부수효과는 이 상태 머신이 아니라 기존
 * {@code PaymentTransactionService}의 도메인 메서드(Order#confirmSuccess/failPayment/cancelOrder)가
 * 그대로 수행한다. 이 상태 머신은 "그 메서드를 호출해도 되는 상태인가"만 검증한다.</p>
 */
@Configuration
@EnableStateMachineFactory(name = "orderStateMachineFactory")
public class OrderStateMachineConfig extends EnumStateMachineConfigurerAdapter<TicketOrderStatus, OrderEvent> {

    @Override
    public void configure(StateMachineStateConfigurer<TicketOrderStatus, OrderEvent> states) throws Exception {
        states
                .withStates()
                .initial(TicketOrderStatus.PENDING)
                .states(EnumSet.allOf(TicketOrderStatus.class))
                .end(TicketOrderStatus.FAIL)
                .end(TicketOrderStatus.CANCEL);
    }

    @Override
    public void configure(StateMachineTransitionConfigurer<TicketOrderStatus, OrderEvent> transitions) throws Exception {
        transitions
                .withExternal()
                    .source(TicketOrderStatus.PENDING).target(TicketOrderStatus.SUCCESS).event(OrderEvent.CONFIRM_SUCCESS)
                    .and()
                .withExternal()
                    .source(TicketOrderStatus.PENDING).target(TicketOrderStatus.FAIL).event(OrderEvent.CONFIRM_FAIL)
                    .and()
                .withExternal()
                    .source(TicketOrderStatus.SUCCESS).target(TicketOrderStatus.CANCEL).event(OrderEvent.CANCEL);
    }
}

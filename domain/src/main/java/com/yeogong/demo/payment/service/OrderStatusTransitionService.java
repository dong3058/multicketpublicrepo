package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.entity.OrderEvent;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.InvalidOrderStatusTransitionException;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.statemachine.StateMachine;
import org.springframework.statemachine.StateMachineEventResult;
import org.springframework.statemachine.config.StateMachineFactory;
import org.springframework.statemachine.support.DefaultStateMachineContext;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * {@code OrderStateMachineConfig}에 정의된 규칙에 따라 상태 전이 가능 여부만 검증한다.
 *
 * <p>{@link com.yeogong.demo.member.service.MemberStatusTransitionService}와 달리 Order 엔티티를
 * 직접 갱신하지 않는다 — Order는 {@code confirmSuccess()}/{@code failPaymentWithFullRefund()}/
 * {@code cancelOrder(LocalDateTime, long)}처럼 상태 전이마다 재고 복원·환불액 계산 등 서로 다른
 * 부수효과가 함께 얽혀있는 전용 메서드를 이미 갖고 있어서,
 * 이 서비스가 "허용되는 전이인가"만 판단하고 실제 반영은 호출부가 기존 메서드로 그대로 수행한다.</p>
 *
 * <p>spring-statemachine의 {@code Action<S,E>}로 재고 복원 같은 부수효과까지 전이 안에 넣는 것도
 * 기술적으로는 가능하지만 채택하지 않았다 — action에서 던진 예외는 {@code sendEventCollect().block()}
 * 밖으로 자동 전파되지 않고 {@code stateMachine.hasStateMachineError()}라는 별도 채널로 흡수되어,
 * 매번 그 플래그를 명시적으로 체크하지 않으면 부수효과 실패에도 전이가 그대로 완료돼버릴 위험이 있다.</p>
 */
@Service
@RequiredArgsConstructor
public class OrderStatusTransitionService {

    private final StateMachineFactory<TicketOrderStatus, OrderEvent> orderStateMachineFactory;

    /**
     * {@code currentStatus}에서 {@code event}가 허용되지 않으면
     * {@link InvalidOrderStatusTransitionException}을 던진다. 허용되면 전이 후 도달하는 상태를 반환한다
     * (호출부는 참고용으로만 쓰고, 실제 엔티티 반영은 각자의 도메인 메서드로 한다).
     */
    public TicketOrderStatus assertTransition(TicketOrderStatus currentStatus, OrderEvent event) {
        StateMachine<TicketOrderStatus, OrderEvent> stateMachine = orderStateMachineFactory.getStateMachine(UUID.randomUUID());
        stateMachine.stopReactively().block();
        stateMachine.getStateMachineAccessor().doWithAllRegions(access ->
                access.resetStateMachineReactively(new DefaultStateMachineContext<>(currentStatus, null, null, null)).block());
        stateMachine.startReactively().block();

        Message<OrderEvent> message = MessageBuilder.withPayload(event).build();
        List<StateMachineEventResult<TicketOrderStatus, OrderEvent>> results =
                stateMachine.sendEventCollect(Mono.just(message)).block();
        stateMachine.stopReactively().block();

        boolean accepted = results != null && results.stream()
                .anyMatch(result -> result.getResultType() == StateMachineEventResult.ResultType.ACCEPTED);

        if (!accepted) {
            throw new InvalidOrderStatusTransitionException(
                    "허용되지 않는 주문 상태 전이입니다: " + currentStatus + " --(" + event + ")--> ?");
        }

        return stateMachine.getState().getId();
    }
}

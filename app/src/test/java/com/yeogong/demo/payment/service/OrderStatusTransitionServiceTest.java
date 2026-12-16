package com.yeogong.demo.payment.service;

import com.yeogong.demo.config.statemachine.OrderStateMachineConfig;
import com.yeogong.demo.payment.entity.OrderEvent;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.exception.InvalidOrderStatusTransitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 실제 {@link OrderStateMachineConfig}에 정의된 상태 머신을 그대로 사용해 전이 규칙을 검증한다.
 * DB/Redis 없이 상태 머신 관련 빈만 올리는 경량 컨텍스트.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = {OrderStateMachineConfig.class, OrderStatusTransitionService.class})
class OrderStatusTransitionServiceTest {

    @Autowired
    private OrderStatusTransitionService orderStatusTransitionService;

    @ParameterizedTest(name = "{0} --({1})--> {2}")
    @MethodSource("validTransitions")
    @DisplayName("정의된 전이는 허용되고 도달 상태를 반환한다")
    void assertTransition_allowed(TicketOrderStatus from, OrderEvent event, TicketOrderStatus expected) {
        TicketOrderStatus result = orderStatusTransitionService.assertTransition(from, event);

        assertThat(result).isEqualTo(expected);
    }

    static Stream<Arguments> validTransitions() {
        return Stream.of(
                Arguments.of(TicketOrderStatus.PENDING, OrderEvent.CONFIRM_SUCCESS, TicketOrderStatus.SUCCESS),
                Arguments.of(TicketOrderStatus.PENDING, OrderEvent.CONFIRM_FAIL, TicketOrderStatus.FAIL),
                Arguments.of(TicketOrderStatus.SUCCESS, OrderEvent.CANCEL, TicketOrderStatus.CANCEL)
        );
    }

    @ParameterizedTest(name = "{0} --({1})--> 거부")
    @MethodSource("invalidTransitions")
    @DisplayName("정의되지 않은 전이(PENDING→CANCEL 포함)는 예외를 던진다")
    void assertTransition_rejected(TicketOrderStatus from, OrderEvent event) {
        assertThatThrownBy(() -> orderStatusTransitionService.assertTransition(from, event))
                .isInstanceOf(InvalidOrderStatusTransitionException.class);
    }

    static Stream<Arguments> invalidTransitions() {
        return Stream.of(
                // 확정 전 취소는 CANCEL이 아니라 CONFIRM_FAIL로 처리하는 기존 설계상 의도적으로 막혀있다.
                Arguments.of(TicketOrderStatus.PENDING, OrderEvent.CANCEL),
                Arguments.of(TicketOrderStatus.SUCCESS, OrderEvent.CONFIRM_SUCCESS),
                Arguments.of(TicketOrderStatus.SUCCESS, OrderEvent.CONFIRM_FAIL),
                Arguments.of(TicketOrderStatus.FAIL, OrderEvent.CONFIRM_SUCCESS),
                Arguments.of(TicketOrderStatus.FAIL, OrderEvent.CONFIRM_FAIL),
                Arguments.of(TicketOrderStatus.FAIL, OrderEvent.CANCEL),
                Arguments.of(TicketOrderStatus.CANCEL, OrderEvent.CONFIRM_SUCCESS),
                Arguments.of(TicketOrderStatus.CANCEL, OrderEvent.CONFIRM_FAIL),
                Arguments.of(TicketOrderStatus.CANCEL, OrderEvent.CANCEL)
        );
    }
}

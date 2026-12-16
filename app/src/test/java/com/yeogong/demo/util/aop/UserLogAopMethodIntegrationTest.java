package com.yeogong.demo.util.aop;

import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.payment.port.OrderStockPort;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.payment.service.OrderStatusTransitionService;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.payment.service.PaymentTransactionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * UserLogAop 가 실제 Spring Proxy를 통해 작동하는지 검증하는 통합 테스트.
 * 전체 컨텍스트 대신 최소 빈만 로드하여 AOP 위빙을 확인한다.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = UserLogAopMethodIntegrationTest.TestConfig.class)
class UserLogAopMethodIntegrationTest {

    @Configuration
    @EnableAspectJAutoProxy
    @EnableTransactionManagement
    static class TestConfig {

        @Bean
        UserLogAop userLogAop(com.yeogong.demo.userlog.port.UserLogBuffer userLogBuffer) {
            return new UserLogAop(userLogBuffer);
        }

        @Bean
        PaymentTransactionService paymentTransactionService(
                OrderPort orderPort,
                OrderStockPort orderStockPort,
                TicketPurchaseLogPort ticketPurchaseLogPort,
                OrderStatusTransitionService orderStatusTransitionService,
                OutboxEventPublisher outboxEventPublisher,
                PlatformTransactionManager transactionManager) {
            return new PaymentTransactionService(orderPort, orderStockPort, ticketPurchaseLogPort,
                    orderStatusTransitionService, outboxEventPublisher, transactionManager);
        }

        @Bean MemberPort memberPort()        { return mock(MemberPort.class); }
        @Bean OrderPort         orderRepository()                { return mock(OrderPort.class); }
        @Bean TicketDatePort    ticketDatePort()           { return mock(TicketDatePort.class); }
        @Bean OrderStockPort    orderStockPort()           { return mock(OrderStockPort.class); }
        @Bean TicketPurchaseLogPort ticketPurchaseLogPort()      { return mock(TicketPurchaseLogPort.class); }
        @Bean OrderStatusTransitionService orderStatusTransitionService() { return mock(OrderStatusTransitionService.class); }
        @Bean OutboxEventPublisher    outboxEventPublisher()           { return mock(OutboxEventPublisher.class); }
        @Bean com.yeogong.demo.userlog.port.UserLogBuffer userLogBuffer() { return mock(com.yeogong.demo.userlog.port.UserLogBuffer.class); }

        @Bean
        PlatformTransactionManager transactionManager() {
            return mock(PlatformTransactionManager.class, Answers.RETURNS_MOCKS);
        }
    }

    @Autowired PaymentTransactionService        service;
    @Autowired OrderPort                 orderRepository;
    @Autowired TicketDatePort            ticketDatePort;
    @Autowired TicketPurchaseLogPort     ticketPurchaseLogPort;

    @BeforeEach
    void resetMocks() {
        reset(orderRepository, ticketDatePort, ticketPurchaseLogPort);
    }

    @AfterEach
    void clearSecurityContext() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    // ════════════════════════════════════════════════════════════════════
    //  confirmFail — 예외 시나리오
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("confirmFail — 예외 시나리오")
    class ConfirmFailExceptionTests {

        @Test
        @DisplayName("주문 조회 실패 시 TicketException이 발생한다")
        void confirmFail_orderNotFound_throwsException() {
            Long orderId = 99L;
            when(orderRepository.findById(orderId)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.confirmFail(orderId))
                    .isInstanceOf(TicketException.class);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  webhookConfirmCancel — 예외 시나리오
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("webhookConfirmCancel — 예외 시나리오")
    class WebhookConfirmCancelExceptionTests {

        @Test
        @DisplayName("주문 조회 실패 시 TicketException이 발생한다")
        void webhookConfirmCancel_orderNotFound_throwsException() {
            Long orderId = 20L;
            when(orderRepository.findById(orderId)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.webhookConfirmCancel(orderId, LocalDateTime.now(), 0L))
                    .isInstanceOf(TicketException.class);
        }
    }
}

package com.yeogong.demo.creator;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.creator.dto.BulkTicketReceivedResponse;
import com.yeogong.demo.creator.service.CreatorService;
import com.yeogong.demo.inquiry.InquiryService;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.service.PerformanceRegisterService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.ticket.service.TicketAccountService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/**
 * task.md 6-6 — 일괄 티켓 수령 처리({@link CreatorService#markTicketReceivedBulk})는 하나가 실패해도
 * 나머지는 계속 처리하고, 성공·실패 목록을 함께 반환해야 한다(순차 단건 호출 중 일부만 처리된 채
 * 알 수 없는 상태로 남는 문제를 없애기 위함). {@code @IsWriter}는 AOP 프록시를 통해서만 동작하므로
 * 이 단위 테스트(프록시 없이 직접 호출)에서는 검증되지 않는다 — 소유권 검증은 CheckIsWriterAopTest가 담당한다.
 */
@ExtendWith(MockitoExtension.class)
class CreatorServiceTicketReceivedBulkTest {

    @Mock private PerformanceRegisterService performanceRegisterService;
    @Mock private PerformanceUpdateService performanceUpdateService;
    @Mock private PerformancePort performancePort;
    @Mock private MemberService memberService;
    @Mock private TicketAccountService ticketAccountService;
    @Mock private TicketDatePort ticketDatePort;
    @Mock private OrderPort orderPort;
    @Mock private InquiryService inquiryService;
    @Mock private SettlementPort settlementPort;

    private CreatorService creatorService;

    private static final Long PERFORMANCE_ID = 1L;

    @BeforeEach
    void setUp() {
        creatorService = new CreatorService(performanceRegisterService, performanceUpdateService,
                performancePort, memberService, ticketAccountService, ticketDatePort,
                orderPort, inquiryService, settlementPort);
    }

    @Test
    @DisplayName("일부 주문이 실패해도 나머지는 계속 처리되고, 성공·실패 목록을 함께 반환한다")
    void partialFailure_stillProcessesRestAndReportsBoth() {
        Order ok1 = mockOrderOf(PERFORMANCE_ID);
        Order alreadyReceived = mockOrderOf(PERFORMANCE_ID);
        doThrow(new TicketException("이미 티켓 수령 처리가 완료되어 변경할 수 없습니다."))
                .when(alreadyReceived).markTicketReceived(any());
        Order wrongPerformance = mockOrderOf(999L);
        Order ok2 = mockOrderOf(PERFORMANCE_ID);

        when(orderPort.findById(1L)).thenReturn(Optional.of(ok1));
        when(orderPort.findById(2L)).thenReturn(Optional.of(alreadyReceived));
        when(orderPort.findById(3L)).thenReturn(Optional.of(wrongPerformance));
        when(orderPort.findById(4L)).thenReturn(Optional.of(ok2));
        when(orderPort.findById(5L)).thenReturn(Optional.empty());

        BulkTicketReceivedResponse result = creatorService.markTicketReceivedBulk(
                PERFORMANCE_ID, List.of(1L, 2L, 3L, 4L, 5L));

        assertThat(result.getSucceededOrderIds()).containsExactly(1L, 4L);
        assertThat(result.getFailed()).extracting(BulkTicketReceivedResponse.FailedItem::orderId)
                .containsExactly(2L, 3L, 5L);
        assertThat(result.getFailed())
                .filteredOn(f -> f.orderId().equals(2L))
                .extracting(BulkTicketReceivedResponse.FailedItem::reason)
                .containsExactly("이미 티켓 수령 처리가 완료되어 변경할 수 없습니다.");
        assertThat(result.getFailed())
                .filteredOn(f -> f.orderId().equals(3L))
                .extracting(BulkTicketReceivedResponse.FailedItem::reason)
                .containsExactly("해당 공연의 주문이 아닙니다.");
    }

    @Test
    @DisplayName("전부 성공하면 failed는 비어있다")
    void allSucceed_failedIsEmpty() {
        Order ok = mockOrderOf(PERFORMANCE_ID);
        when(orderPort.findById(1L)).thenReturn(Optional.of(ok));

        BulkTicketReceivedResponse result = creatorService.markTicketReceivedBulk(PERFORMANCE_ID, List.of(1L));

        assertThat(result.getSucceededOrderIds()).containsExactly(1L);
        assertThat(result.getFailed()).isEmpty();
    }

    private Order mockOrderOf(Long performanceId) {
        Order order = org.mockito.Mockito.mock(Order.class);
        Performance performance = org.mockito.Mockito.mock(Performance.class);
        when(performance.getId()).thenReturn(performanceId);
        when(order.getPerformance()).thenReturn(performance);
        return order;
    }
}

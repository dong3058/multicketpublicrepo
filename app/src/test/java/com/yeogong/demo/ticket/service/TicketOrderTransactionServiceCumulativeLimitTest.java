package com.yeogong.demo.ticket.service;

import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.payment.port.OrderStockPort;
import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.dto.TicketPurchaseItem;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequest;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.exception.TicketException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * TicketOrderTransactionService.createOrderAndDeduct() — 회차 누적 매수 기반 인당 구매 제한 단위 테스트.
 *
 * <p>같은 회원의 동시 요청 순차 처리는 {@link MemberPurchaseLock}의 몫이라 여기서는 다루지 않고
 * ({@link MemberPurchaseLockTest}, {@link TicketPurchaseCumulativeLimitConcurrencyTest} 참고),
 * "기존 누적 매수 + 요청 매수 &lt;= 인당 최대 매수" 판단과 그 조회 조건만 검증한다.</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketOrderTransactionServiceCumulativeLimitTest {

    @Mock private OrderStockPort orderStockPort;
    @Mock private TicketPurchaseLogPort ticketPurchaseLogPort;
    @Mock private DiscountPort discountPort;

    @InjectMocks private TicketOrderTransactionService ticketOrderTransactionService;

    private static final Long TICKET_DATE_ID = 1L;
    private static final Long PERFORMANCE_ID = 10L;
    private static final Long MEMBER_ID      = 99L;

    private Member      mockMember;
    private Performance mockPerformance;
    private TicketDate  mockTicketDate;

    @BeforeEach
    void setUp() {
        mockMember = mock(Member.class);
        when(mockMember.getId()).thenReturn(MEMBER_ID);
        lenient().when(mockMember.getName()).thenReturn("결제자");
        lenient().when(mockMember.getPhoneNumber()).thenReturn("01012345678");

        mockPerformance = mock(Performance.class);
        when(mockPerformance.getId()).thenReturn(PERFORMANCE_ID);

        mockTicketDate = mock(TicketDate.class);
        when(mockTicketDate.getId()).thenReturn(TICKET_DATE_ID);

        when(orderStockPort.insertOrderDeductingStock(any(Order.class), any(), anyList(), anyLong()))
                .thenReturn(Optional.of(1L));
    }

    private TicketPurchaseRequest buildRequest(long count) {
        TicketPurchaseItem item = new TicketPurchaseItem();
        ReflectionTestUtils.setField(item, "ticketType", TicketType.NORMAL);
        ReflectionTestUtils.setField(item, "count", count);

        TicketPurchaseRequest req = new TicketPurchaseRequest();
        ReflectionTestUtils.setField(req, "ticketDateId", TICKET_DATE_ID);
        ReflectionTestUtils.setField(req, "performanceId", PERFORMANCE_ID);
        ReflectionTestUtils.setField(req, "ticketItems", List.of(item));
        return req;
    }

    private void givenLimit(Integer maxPerPerson, long alreadyReserved) {
        when(mockPerformance.getMaxReservationPerPerson()).thenReturn(maxPerPerson);
        when(ticketPurchaseLogPort.sumCountByMemberAndTicketDateAndStatusIn(
                eq(MEMBER_ID), eq(TICKET_DATE_ID), anyList())).thenReturn(alreadyReserved);
    }

    @Test
    @DisplayName("기존 2매 + 요청 3매 > 최대 4매 → TicketException, 재고 차감·주문 저장 없음")
    void exceedsCumulativeLimit_throwsBeforeDeduction() {
        givenLimit(4, 2L);

        assertThatThrownBy(() -> ticketOrderTransactionService
                .createOrderAndDeduct(mockMember, mockTicketDate, mockPerformance,
                        Map.of(TicketType.NORMAL, 50_000L), buildRequest(3L), ReservationChannel.WEB))
                .isInstanceOf(TicketException.class)
                .hasMessageContaining("해당 회차의 인당 최대 예매 수량을 초과")
                .hasMessageContaining("최대 4매")
                .hasMessageContaining("기존 예매 2매")
                .hasMessageContaining("요청 3매");

        verify(orderStockPort, never()).insertOrderDeductingStock(any(), any(), anyList(), anyLong());
    }

    @Test
    @DisplayName("기존 2매 + 요청 2매 = 최대 4매 → 경계값: 같은 회차에 주문이 이미 있어도 추가 예매 성공")
    void exactlyAtCumulativeLimit_succeeds() {
        givenLimit(4, 2L);

        TicketOrderTransactionService.Result result =
                ticketOrderTransactionService.createOrderAndDeduct(mockMember, mockTicketDate, mockPerformance,
                        Map.of(TicketType.NORMAL, 50_000L), buildRequest(2L), ReservationChannel.WEB);

        assertThat(result.order().getOrderId()).isEqualTo(1L);
        verify(orderStockPort).insertOrderDeductingStock(any(), any(), anyList(), eq(2L));
    }

    @Test
    @DisplayName("인당 최대 매수가 없는(null) 공연 → 누적 매수를 조회하지 않고 통과")
    void nullLimit_skipsCumulativeQuery() {
        givenLimit(null, 100L);

        ticketOrderTransactionService.createOrderAndDeduct(mockMember, mockTicketDate, mockPerformance,
                        Map.of(TicketType.NORMAL, 50_000L), buildRequest(5L), ReservationChannel.WEB);

        verify(ticketPurchaseLogPort, never())
                .sumCountByMemberAndTicketDateAndStatusIn(anyLong(), anyLong(), anyList());
        verify(orderStockPort).insertOrderDeductingStock(any(), any(), anyList(), anyLong());
    }

    @Test
    @DisplayName("누적 매수는 같은 회원·같은 회차의 PENDING/SUCCESS 주문만 센다 (FAIL/CANCEL 제외)")
    void cumulativeQuery_targetsSameMemberAndDate_pendingAndSuccessOnly() {
        givenLimit(4, 0L);

        ticketOrderTransactionService.createOrderAndDeduct(mockMember, mockTicketDate, mockPerformance,
                        Map.of(TicketType.NORMAL, 50_000L), buildRequest(1L), ReservationChannel.WEB);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TicketOrderStatus>> statusesCaptor = ArgumentCaptor.forClass(List.class);
        verify(ticketPurchaseLogPort).sumCountByMemberAndTicketDateAndStatusIn(
                eq(MEMBER_ID), eq(TICKET_DATE_ID), statusesCaptor.capture());
        assertThat(statusesCaptor.getValue())
                .containsExactlyInAnyOrder(TicketOrderStatus.PENDING, TicketOrderStatus.SUCCESS);
    }
}

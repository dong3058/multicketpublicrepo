package com.yeogong.demo.kopisrest.service;

import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.kopisrest.port.KopisPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yeogong.demo.kopisrest.dto.TicketListItem;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.kopisrest.mapper.KopisTicketItemMapper;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link KopisTicketExtractionService#stage} — 주문을 티켓 1매 단위로 쪼개는 핵심 로직(채번·금액
 * 배분) 검증. 실제 DB 없이 리포지토리를 mock하고, 매퍼/ObjectMapper는 실제 인스턴스를 써서
 * 저장되는 payload까지 끝까지 확인한다.
 */
@ExtendWith(MockitoExtension.class)
class KopisTicketExtractionServiceTest {

    @Mock
    private OrderPort orderPort;
    @Mock
    private TicketPurchaseLogPort ticketPurchaseLogPort;
    @Mock
    private KopisPort kopisPort;

    private KopisTicketExtractionService service;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new KopisTicketExtractionService(
                orderPort, ticketPurchaseLogPort, kopisPort,
                new KopisTicketItemMapper(), objectMapper);
    }

    @Test
    @DisplayName("예매(1) — 두 권종(2장+1장)을 티켓 3매로 쪼개고, 금액 배분 합이 originalPaidAmount와 정확히 일치한다")
    void stage_paidEvent_splitsIntoOneRowPerTicketWithExactAmountSum() {
        Order order = order(TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", 42L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 13, 0));
        ReflectionTestUtils.setField(order, "paidAmount", 23_000L); // 정가 25000에서 2000원 할인된 실결제액
        ReflectionTestUtils.setField(order, "cancelAmount", 0L);

        TicketPurChaseLog typeA = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(2L).build();
        TicketPurChaseLog typeB = TicketPurChaseLog.builder()
                .order(order).unitPrice(5_000L).ticketType(TicketType.NORMAL).count(1L).build();

        when(orderPort.findById(42L)).thenReturn(Optional.of(order));
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(42L)).thenReturn(List.of(typeA, typeB));

        service.stage(42L, LocalDate.of(2026, 3, 10));

        ArgumentCaptor<KopisOutboundItem> captor = ArgumentCaptor.forClass(KopisOutboundItem.class);
        verify(kopisPort, org.mockito.Mockito.times(3)).save(captor.capture());

        List<TicketListItem> items = captor.getAllValues().stream()
                .map(row -> deserialize(row.getPayload()))
                .toList();

        assertThat(items).hasSize(3);
        assertThat(items).extracting(TicketListItem::getTicketInnb)
                .containsExactly("42-1", "42-2", "42-3"); // 채번 순서 보존
        assertThat(items).allMatch(i -> i.getNtssNmrsSm() == 1L);
        assertThat(items).allMatch(i -> "1".equals(i.getNtssOrCancl()));
        long totalAllocated = items.stream().mapToLong(TicketListItem::getNtssAmountSm).sum();
        assertThat(totalAllocated).isEqualTo(23_000L); // 반올림 잔액까지 정확히 흡수되어 합계 일치

        // 유니크 제약((gubun, target_date, ticket_innb, event_type)) 대상 컬럼도 저장돼야 한다
        assertThat(captor.getAllValues()).extracting(KopisOutboundItem::getTicketInnb)
                .containsExactly("42-1", "42-2", "42-3");
        assertThat(captor.getAllValues()).allMatch(row -> "1".equals(row.getEventType()));
    }

    @Test
    @DisplayName("취소(2) — originalCount 기준으로 쪼개므로 count가 0으로 리셋돼 있어도 매수가 정확하다")
    void stage_cancelEvent_usesOriginalCountDespiteResetCount() {
        Order order = order(TicketOrderStatus.CANCEL);
        ReflectionTestUtils.setField(order, "orderId", 7L);
        ReflectionTestUtils.setField(order, "cancelAt", LocalDateTime.of(2026, 3, 10, 9, 0));
        ReflectionTestUtils.setField(order, "paidAmount", 0L);
        ReflectionTestUtils.setField(order, "cancelAmount", 12_000L); // 전액 환불

        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(12_000L).ticketType(TicketType.NORMAL).count(1L).build();
        log.updateCount(0L); // PaymentTransactionService#confirmCancel이 재고 복원을 위해 리셋한 상태

        when(orderPort.findById(7L)).thenReturn(Optional.of(order));
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(7L)).thenReturn(List.of(log));

        service.stage(7L, LocalDate.of(2026, 3, 10));

        ArgumentCaptor<KopisOutboundItem> captor = ArgumentCaptor.forClass(KopisOutboundItem.class);
        verify(kopisPort).save(captor.capture());

        TicketListItem item = deserialize(captor.getValue().getPayload());
        assertThat(item.getNtssOrCancl()).isEqualTo("2");
        assertThat(item.getTicketInnb()).isEqualTo("7-1");
        assertThat(item.getNtssAmountSm()).isEqualTo(12_000L); // paidAmount(0)+cancelAmount(12000) = originalPaidAmount
    }

    @Test
    @DisplayName("같은 날 예매+취소가 둘 다 일어나면 두 이벤트 모두 보고하고, 같은 티켓은 ticketInnb가 같다")
    void stage_paidAndCancelledSameDay_reportsBothEventsWithMatchingTicketInnb() {
        Order order = order(TicketOrderStatus.CANCEL);
        ReflectionTestUtils.setField(order, "orderId", 9L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 10, 0));
        ReflectionTestUtils.setField(order, "cancelAt", LocalDateTime.of(2026, 3, 10, 18, 0));
        ReflectionTestUtils.setField(order, "paidAmount", 0L);
        ReflectionTestUtils.setField(order, "cancelAmount", 9_000L);

        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(9_000L).ticketType(TicketType.NORMAL).count(1L).build();
        log.updateCount(0L); // 같은 날 안에 취소까지 확정돼 이미 재고 복원 처리됨

        when(orderPort.findById(9L)).thenReturn(Optional.of(order));
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(9L)).thenReturn(List.of(log));

        service.stage(9L, LocalDate.of(2026, 3, 10));

        ArgumentCaptor<KopisOutboundItem> captor = ArgumentCaptor.forClass(KopisOutboundItem.class);
        verify(kopisPort, org.mockito.Mockito.times(2)).save(captor.capture());

        List<TicketListItem> items = captor.getAllValues().stream()
                .map(row -> deserialize(row.getPayload()))
                .toList();

        assertThat(items).extracting(TicketListItem::getNtssOrCancl).containsExactly("1", "2");
        assertThat(items).extracting(TicketListItem::getTicketInnb).containsExactly("9-1", "9-1"); // 같은 티켓
        assertThat(items.get(0).getNtssDt()).isEqualTo("2026-03-10 10:00:00"); // paidAt
        assertThat(items.get(1).getNtssDt()).isEqualTo("2026-03-10 18:00:00"); // cancelAt
    }

    @Test
    @DisplayName("구매 로그의 originalCount 합이 0이면 아무것도 저장하지 않는다")
    void stage_zeroOriginalCount_savesNothing() {
        Order order = order(TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", 1L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 0, 0));

        when(orderPort.findById(1L)).thenReturn(Optional.of(order));
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(1L)).thenReturn(List.of());

        service.stage(1L, LocalDate.of(2026, 3, 10));

        verify(kopisPort, org.mockito.Mockito.never()).save(any());
    }

    private TicketListItem deserialize(String payload) {
        try {
            return objectMapper.readValue(payload, TicketListItem.class);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Member member() {
        return Member.builder()
                .email("buyer@test.com")
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
    }

    private Performance performance() {
        return Performance.builder()
                .kopisId("KOPIS-1")
                .title("테스트 공연")
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .build();
    }

    private Order order(TicketOrderStatus status) {
        return Order.builder()
                .member(member())
                .paymentKey("pk-1")
                .performance(performance())
                .ticketOrderStatus(status)
                .build();
    }
}

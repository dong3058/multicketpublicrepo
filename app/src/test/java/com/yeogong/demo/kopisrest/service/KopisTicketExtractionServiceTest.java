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
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.service.TicketAccountService;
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
import static org.assertj.core.api.Assertions.tuple;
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
    @Mock
    private TicketAccountService ticketAccountService;

    private KopisTicketExtractionService service;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new KopisTicketExtractionService(
                orderPort, ticketPurchaseLogPort, kopisPort, ticketAccountService,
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

    @Test
    @DisplayName("활성 시즌 좌석 수를 주문당 한 번만 읽어 예매·취소 모든 티켓 행의 seatReservat에 넣는다")
    void stage_fillsSeatReservatWithCurrentSeasonAmount() {
        Order order = order(TicketOrderStatus.CANCEL);
        ReflectionTestUtils.setField(order, "orderId", 11L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 10, 0));
        ReflectionTestUtils.setField(order, "cancelAt", LocalDateTime.of(2026, 3, 10, 18, 0));
        ReflectionTestUtils.setField(order, "paidAmount", 0L);
        ReflectionTestUtils.setField(order, "cancelAmount", 20_000L);
        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(2L).build();

        when(orderPort.findById(11L)).thenReturn(Optional.of(order));
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(11L)).thenReturn(List.of(log));
        when(ticketAccountService.findCurrentSeasonAmount(order.getPerformance())).thenReturn(150L);

        service.stage(11L, LocalDate.of(2026, 3, 10));

        ArgumentCaptor<KopisOutboundItem> captor = ArgumentCaptor.forClass(KopisOutboundItem.class);
        verify(kopisPort, org.mockito.Mockito.times(4)).save(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(row -> deserialize(row.getPayload()).getSeatReservat())
                .containsOnly("150");
        verify(ticketAccountService).findCurrentSeasonAmount(order.getPerformance());
    }

    @Test
    @DisplayName("행마다 할인이 다르면 행별 결제액을 그 행의 티켓에만 나누고, 행의 마지막 티켓이 나머지를 흡수한다")
    void stage_discountPerLog_allocatesWithinEachLog() {
        Order order = paidOrder(50L, 24_000L);
        TicketPurChaseLog student = discountedLog(order, 3L, "학생", DiscountType.PERCENT, "50", 15_001L);
        TicketPurChaseLog early = discountedLog(order, 1L, "조기 예매", DiscountType.FIXED, "3000", 3_000L);
        TicketPurChaseLog plain = TicketPurChaseLog.builder()
                .order(order).unitPrice(2_001L).ticketType(TicketType.NORMAL).count(1L).build();
        plain.recordDiscount(null, 0L);
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(50L)).thenReturn(List.of(student, early, plain));

        List<TicketListItem> items = stageAndRead(50L, 5);

        // 학생 행 14,999원 → 4,999 + 4,999 + 5,001
        assertThat(items).extracting(TicketListItem::getNtssAmountSm)
                .containsExactly(4_999L, 4_999L, 5_001L, 7_000L, 2_001L);
        assertThat(items).extracting(TicketListItem::getDscntAmout)
                .containsExactly(5_001L, 5_001L, 4_999L, 3_000L, 0L);
        assertThat(items).extracting(TicketListItem::getDscntKndNm)
                .containsExactly("학생", "학생", "학생", "조기 예매", "미적용");
        assertThat(items).extracting(TicketListItem::getDscntKndCode)
                .containsExactly("03", "03", "03", "03", "00");
        assertThat(items.stream().mapToLong(TicketListItem::getNtssAmountSm).sum()).isEqualTo(24_000L);
    }

    @Test
    @DisplayName("할인이 섞인 주문을 일부 환불로 취소해도 취소 행의 금액·할인은 예매 행과 같다")
    void stage_discountPerLog_cancelRowsMatchPaidRows() {
        Order order = order(TicketOrderStatus.CANCEL);
        ReflectionTestUtils.setField(order, "orderId", 51L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 10, 0));
        ReflectionTestUtils.setField(order, "cancelAt", LocalDateTime.of(2026, 3, 10, 18, 0));
        ReflectionTestUtils.setField(order, "paidAmount", 2_000L);
        ReflectionTestUtils.setField(order, "cancelAmount", 10_000L);
        when(orderPort.findById(51L)).thenReturn(Optional.of(order));
        TicketPurChaseLog student = discountedLog(order, 1L, "학생", DiscountType.PERCENT, "50", 5_000L);
        TicketPurChaseLog early = discountedLog(order, 1L, "조기 예매", DiscountType.FIXED, "3000", 3_000L);
        student.updateCount(0L);
        early.updateCount(0L);
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(51L)).thenReturn(List.of(student, early));

        List<TicketListItem> items = stageAndRead(51L, 4);

        assertThat(items)
                .extracting(TicketListItem::getNtssOrCancl, TicketListItem::getTicketInnb,
                        TicketListItem::getNtssAmountSm, TicketListItem::getDscntKndNm)
                .containsExactly(
                        tuple("1", "51-1", 5_000L, "학생"),
                        tuple("1", "51-2", 7_000L, "조기 예매"),
                        tuple("2", "51-1", 5_000L, "학생"),
                        tuple("2", "51-2", 7_000L, "조기 예매"));
    }

    @Test
    @DisplayName("행별 결제액 합이 주문 결제액과 다르면 정가 비례로 나눠 합계를 주문 결제액에 맞춘다")
    void stage_logSumMismatch_fallsBackToProportional() {
        Order order = paidOrder(52L, 10_001L);
        TicketPurChaseLog first = discountedLog(order, 1L, "학생", DiscountType.PERCENT, "50", 5_000L);
        TicketPurChaseLog second = discountedLog(order, 1L, "조기 예매", DiscountType.FIXED, "3000", 3_000L);
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(52L)).thenReturn(List.of(first, second));

        assertThat(stageAndRead(52L, 2)).extracting(TicketListItem::getNtssAmountSm)
                .containsExactly(5_000L, 5_001L);
    }

    @Test
    @DisplayName("할인명만 채워지고 행별 할인 금액은 없는 과거 주문 — 예매·취소 행 모두 같은 금액과 로그의 할인명으로 나간다")
    void stage_backfilledLegacyLogs_keepDiscountNameOnPaidAndCancelRows() {
        Order order = order(TicketOrderStatus.CANCEL);
        ReflectionTestUtils.setField(order, "orderId", 53L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 10, 0));
        ReflectionTestUtils.setField(order, "cancelAt", LocalDateTime.of(2026, 3, 10, 18, 0));
        ReflectionTestUtils.setField(order, "paidAmount", 0L);
        ReflectionTestUtils.setField(order, "cancelAmount", 18_000L); // 정가 20,000원에서 10% 할인
        when(orderPort.findById(53L)).thenReturn(Optional.of(order));
        TicketPurChaseLog first = backfilledLog(order);
        TicketPurChaseLog second = backfilledLog(order);
        when(ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(53L)).thenReturn(List.of(first, second));

        assertThat(stageAndRead(53L, 4))
                .extracting(TicketListItem::getNtssOrCancl, TicketListItem::getTicketInnb,
                        TicketListItem::getNtssAmountSm, TicketListItem::getDscntAmout,
                        TicketListItem::getDscntKndCode, TicketListItem::getDscntKndNm)
                .containsExactly(
                        tuple("1", "53-1", 9_000L, 1_000L, "03", "학생"),
                        tuple("1", "53-2", 9_000L, 1_000L, "03", "학생"),
                        tuple("2", "53-1", 9_000L, 1_000L, "03", "학생"),
                        tuple("2", "53-2", 9_000L, 1_000L, "03", "학생"));
    }

    /** 단가 10,000원 1매짜리 과거 구매 로그 — 할인명은 백필됐지만 행별 할인 금액은 알 수 없어 null인 상태를 가정한다. */
    private TicketPurChaseLog backfilledLog(Order order) {
        TicketPurChaseLog log = discountedLog(order, 1L, "학생", DiscountType.PERCENT, "10", 1_000L);
        ReflectionTestUtils.setField(log, "discountAmount", null);
        return log;
    }

    private Order paidOrder(Long orderId, long paidAmount) {
        Order order = order(TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", orderId);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 13, 0));
        order.recordPaidAmount(paidAmount);
        when(orderPort.findById(orderId)).thenReturn(Optional.of(order));
        return order;
    }

    /** 단가 10,000원인 구매 로그 한 행 */
    private TicketPurChaseLog discountedLog(Order order, long count, String name, DiscountType type, String value,
                                            long discountAmount) {
        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(count).build();
        log.recordDiscount(Discount.builder().discountName(name).discountType(type).discountValue(value).build(),
                discountAmount);
        return log;
    }

    private List<TicketListItem> stageAndRead(Long orderId, int expectedRows) {
        service.stage(orderId, LocalDate.of(2026, 3, 10));
        ArgumentCaptor<KopisOutboundItem> captor = ArgumentCaptor.forClass(KopisOutboundItem.class);
        verify(kopisPort, org.mockito.Mockito.times(expectedRows)).save(captor.capture());
        return captor.getAllValues().stream().map(row -> deserialize(row.getPayload())).toList();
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

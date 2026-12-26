package com.yeogong.demo.ticket.service;

import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.payment.port.OrderStockPort;
import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.OrderMemberSnapshot;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.dto.TicketPurchaseItem;
import com.yeogong.demo.ticket.dto.TicketPurchaseItemV3;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequest;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequestV3;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.ticket.policy.AppliedDiscountNames;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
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
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * TicketOrderTransactionService.createOrderAndDeduct() — 할인 적용 단위 테스트.
 *
 * <h3>검증 항목</h3>
 * <ul>
 *   <li>discountId=null → 원가 그대로 반환</li>
 *   <li>PERCENT 할인 → totalPrice × (100 - percent) / 100</li>
 *   <li>FIXED 할인 → totalPrice - value × totalCount (장당 차감)</li>
 *   <li>FIXED 할인이 단가 초과 → 단가까지만 빼서 0원</li>
 *   <li>v3 줄별 할인 → 줄마다 할인 스냅샷·금액 기록, 합계는 주문 금액과 일치</li>
 *   <li>삭제된 할인 → TicketException</li>
 *   <li>다른 공연 할인 → TicketException</li>
 *   <li>존재하지 않는 discountId → TicketException</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketOrderTransactionServiceDiscountTest {

    @Mock private OrderStockPort orderStockPort;
    @Mock private TicketPurchaseLogPort ticketPurchaseLogPort;
    @Mock private DiscountPort discountPort;

    @InjectMocks private TicketOrderTransactionService ticketOrderTransactionService;

    private static final Long TICKET_DATE_ID = 1L;
    private static final Long PERFORMANCE_ID = 10L;
    private static final Long DISCOUNT_ID    = 200L;

    private Performance mockPerformance;
    private TicketDate  mockTicketDate;
    private long        unitPrice;        // NORMAL 단가 — 기본 50,000원

    @BeforeEach
    void setUp() {
        // Performance
        mockPerformance = mock(Performance.class);
        // Mockito는 Integer 반환을 0으로 채우므로 명시적으로 null(인당 한도 없음)을 둔다 — 누적 매수 검사는 별도 테스트에서 다룬다.
        lenient().when(mockPerformance.getMaxReservationPerPerson()).thenReturn(null);
        when(mockPerformance.getId()).thenReturn(PERFORMANCE_ID);

        // TicketDate
        mockTicketDate = mock(TicketDate.class);
        when(mockTicketDate.getId()).thenReturn(TICKET_DATE_ID);

        unitPrice = 50_000L;

        // 공통 stub — 재고 차감 성공, 새 주문 id 1(쓰기 직전 Order에 채운 상태·금액을 캡처로 확인한다).
        when(orderStockPort.insertOrderDeductingStock(any(Order.class), any(), anyList(), anyLong()))
                .thenReturn(Optional.of(1L));
    }

    // ════════════════════════════════════════════════════════════════════
    //  할인 없음
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("할인 미적용")
    class NoDiscount {

        @Test
        @DisplayName("discountId=null → 원가 그대로 반환 (1장 × 50,000 = 50,000)")
        void noDiscount_returnsOriginalPrice() {
            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 1L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(50_000L);
            verifyNoInteractions(discountPort);
        }

        @Test
        @DisplayName("discountId=null, 2장 → 100,000원")
        void noDiscount_2tickets_100000() {
            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 2L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(100_000L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  PERCENT 할인
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("PERCENT 할인 적용")
    class PercentDiscount {

        @Test
        @DisplayName("PERCENT 10% — 1장 50,000 → 45,000")
        void percent10_1ticket_45000() {
            stubDiscount(DISCOUNT_ID, DiscountType.PERCENT, "10", false);

            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 1L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(45_000L);
        }

        @Test
        @DisplayName("PERCENT 10% — 2장 100,000 → 90,000")
        void percent10_2tickets_90000() {
            stubDiscount(DISCOUNT_ID, DiscountType.PERCENT, "10", false);

            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 2L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(90_000L);
        }

        @Test
        @DisplayName("PERCENT 100% — 전액 무료 → 0원, 무료 주문 즉시 확정(SUCCESS·paidAt이 채워진 채로 저장)")
        void percent100_fullDiscount_0() {
            stubDiscount(DISCOUNT_ID, DiscountType.PERCENT, "100", false);

            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 1L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(0L);
            assertThat(savedOrder().getTicketOrderStatus()).isEqualTo(TicketOrderStatus.SUCCESS);
            assertThat(savedOrder().getPaidAt()).isNotNull();
        }

        @Test
        @DisplayName("PERCENT 0% → 원가 그대로")
        void percent0_noChange() {
            stubDiscount(DISCOUNT_ID, DiscountType.PERCENT, "0", false);

            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 1L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(50_000L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  FIXED 할인 (장당 차감)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("FIXED 할인 적용 (장당 차감)")
    class FixedDiscount {

        @Test
        @DisplayName("FIXED 1,000원 × 1장 — 50,000 - 1,000 = 49,000")
        void fixed1000_1ticket_49000() {
            stubDiscount(DISCOUNT_ID, DiscountType.FIXED, "1000", false);

            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 1L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(49_000L);
        }

        @Test
        @DisplayName("FIXED 1,000원 × 2장 — 100,000 - (1,000 × 2) = 98,000")
        void fixed1000_2tickets_98000() {
            stubDiscount(DISCOUNT_ID, DiscountType.FIXED, "1000", false);

            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 2L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(98_000L);
        }

        @Test
        @DisplayName("FIXED 1,000원 × 3장 — 150,000 - 3,000 = 147,000")
        void fixed1000_3tickets_147000() {
            stubDiscount(DISCOUNT_ID, DiscountType.FIXED, "1000", false);

            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 3L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(147_000L);
        }

        @Test
        @DisplayName("FIXED 할인이 단가 초과 → 단가까지만 할인돼 0원")
        void fixed_exceedsTotal_returns0() {
            // 단가 50,000, FIXED 100,000 → 장당 min(100,000, 50,000) = 50,000 할인
            stubDiscount(DISCOUNT_ID, DiscountType.FIXED, "100000", false);

            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 1L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(0L);
        }

        @Test
        @DisplayName("FIXED 0원 → 할인 없이 원가 그대로")
        void fixed0_noChange() {
            stubDiscount(DISCOUNT_ID, DiscountType.FIXED, "0", false);

            TicketOrderTransactionService.Result result =
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 2L), ReservationChannel.WEB);

            assertThat(result.totalPrice()).isEqualTo(100_000L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  할인 유효성 오류
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("할인 유효성 오류")
    class DiscountValidationError {

        @Test
        @DisplayName("삭제된 할인 사용 → TicketException")
        void deletedDiscount_throwsTicketException() {
            stubDiscount(DISCOUNT_ID, DiscountType.PERCENT, "10", true); // deleted=true

            assertThatThrownBy(() ->
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("유효하지 않은 할인");
        }

        @Test
        @DisplayName("다른 공연의 할인 사용 → TicketException")
        void discountFromOtherPerformance_throwsTicketException() {
            // 다른 공연(id=999L)에 속한 할인 (요청 performanceId=10L와 불일치)
            Performance otherPerf = Performance.builder()
                    .title("다른 공연")
                    .venue_name("다른 극장")
                    .start_date(java.time.LocalDateTime.now().plusDays(1))
                    .area(Area.SEOUL.getKoreanName())
                    .isOpenRun(false)
                    .build();
            ReflectionTestUtils.setField(otherPerf, "id", 999L);

            Discount wrongDiscount = Discount.builder()
                    .season(SeasonFixture.first(otherPerf))
                    .discountType(DiscountType.PERCENT)
                    .discountValue("10")
                    .build();
            ReflectionTestUtils.setField(wrongDiscount, "id", DISCOUNT_ID);
            when(discountPort.findAllById(List.of(DISCOUNT_ID))).thenReturn(List.of(wrongDiscount));

            assertThatThrownBy(() ->
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("해당 공연에 적용 가능한 할인이 아닙니다");
        }

        @Test
        @DisplayName("존재하지 않는 discountId → TicketException")
        void nonExistentDiscountId_throwsTicketException() {
            when(discountPort.findAllById(List.of(DISCOUNT_ID))).thenReturn(List.of());

            assertThatThrownBy(() ->
                    ticketOrderTransactionService.createOrderAndDeduct(
                            mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("할인 정보를 찾을 수 없습니다");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  Order에 할인 적용 여부 검증
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Order에 할인 스냅샷 설정")
    class OrderDiscountAssociation {

        @Test
        @DisplayName("할인 적용 시 할인 스냅샷·결제 금액·할인액이 채워진 채로 주문이 저장된다")
        void discount_applied_orderApplyDiscountCalled() {
            Discount discount = namedDiscount(DISCOUNT_ID, "학생", DiscountType.PERCENT, "10");
            when(discountPort.findAllById(List.of(DISCOUNT_ID))).thenReturn(List.of(discount));

            ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 1L), ReservationChannel.WEB);

            Order saved = savedOrder();
            assertThat(saved.getAppliedDiscountType()).isEqualTo(discount.getDiscountType());
            assertThat(saved.getAppliedDiscountValue()).isEqualTo(discount.getDiscountValue());
            assertThat(orderDiscountName()).isEqualTo("학생");
            assertThat(saved.getPaidAmount()).isEqualTo(45_000L);
            // 원가 50,000의 10% = 5,000 — 실제 계산된 할인액이 그대로 기록돼야 한다.
            assertThat(saved.getDiscountAmount()).isEqualTo(5_000L);
        }

        @Test
        @DisplayName("discountId=null → 할인 스냅샷 없이, 결제 금액과 할인액 0이 채워진 채로 저장된다")
        void noDiscount_orderApplyDiscountNotCalled() {
            ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 1L), ReservationChannel.WEB);

            Order saved = savedOrder();
            assertThat(saved.getAppliedDiscountType()).isNull();
            assertThat(saved.getPaidAmount()).isEqualTo(50_000L);
            // 할인이 없어도 "0원 할인"임을 명시적으로 기록한다 — null(컬럼 도입 이전 과거 주문)과 구분하기 위해서다.
            assertThat(saved.getDiscountAmount()).isEqualTo(0L);
        }

        @Test
        @DisplayName("FIXED 할인 + 2장 → recordDiscountAmount는 원가(장당가격×수량) 기준 실제 차감액을 기록한다")
        void fixedDiscountWithMultipleTickets_recordsActualDeductedAmount() {
            // 단가 50,000 × 2장 = 원가 100,000, FIXED 1,000원 할인은 대상 티켓 장당 차감(TicketDiscountPolicy)
            // → 100,000 - 1,000*2 = 98,000, 할인액은 100,000 - 98,000 = 2,000.
            Discount discount = buildRealDiscount(DISCOUNT_ID, DiscountType.FIXED, "1000");
            when(discountPort.findAllById(List.of(DISCOUNT_ID))).thenReturn(List.of(discount));

            ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 2L), ReservationChannel.WEB);

            assertThat(savedOrder().getDiscountAmount()).isEqualTo(2_000L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  v3 — 줄마다 다른 할인
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("v3 줄별 할인 — 티켓 한 장에는 그 줄의 할인 하나만 적용된다")
    class LineDiscounts {

        private static final Long OTHER_DISCOUNT_ID = 201L;

        @Test
        @DisplayName("PERCENT·FIXED·미적용 줄을 섞으면 줄별 금액이 구매 로그에 남고 합계가 주문 금액과 같다")
        void mixedDiscounts_recordedPerLineAndSummedOnOrder() {
            Discount student = namedDiscount(DISCOUNT_ID, "학생", DiscountType.PERCENT, "10");
            Discount early = namedDiscount(OTHER_DISCOUNT_ID, "조기 예매", DiscountType.FIXED, "3000");
            // 조회 결과 순서가 요청 순서와 달라도 할인명은 요청 순서를 따라야 한다.
            when(discountPort.findAllById(List.of(DISCOUNT_ID, OTHER_DISCOUNT_ID))).thenReturn(List.of(early, student));

            TicketOrderTransactionService.Result result =
                    purchaseV3(itemV3(1, DISCOUNT_ID), itemV3(2, OTHER_DISCOUNT_ID), itemV3(1, null));

            // 원가 200,000 - (5,000 + 3,000 × 2)
            assertThat(result.totalPrice()).isEqualTo(189_000L);
            assertThat(savedLogs())
                    .extracting(TicketPurChaseLog::getCount, TicketPurChaseLog::getAppliedDiscountType,
                            TicketPurChaseLog::getAppliedDiscountValue, TicketPurChaseLog::getAppliedDiscountName,
                            TicketPurChaseLog::getDiscountAmount, TicketPurChaseLog::resolvePaidAmount)
                    .containsExactly(
                            tuple(1L, DiscountType.PERCENT, "10", "학생", 5_000L, 45_000L),
                            tuple(2L, DiscountType.FIXED, "3000", "조기 예매", 6_000L, 94_000L),
                            tuple(1L, null, null, null, 0L, 50_000L));

            Order saved = savedOrder();
            assertThat(saved.getPaidAmount()).isEqualTo(189_000L);
            assertThat(saved.getDiscountAmount()).isEqualTo(11_000L);
            assertThat(saved.getAppliedDiscountType()).isNull();
            assertThat(saved.getAppliedDiscountValue()).isNull();
            assertThat(orderDiscountName()).isEqualTo("학생, 조기 예매");
        }

        @Test
        @DisplayName("같은 할인을 여러 줄에 쓰면 한 번만 조회하고, 주문에는 그 할인 하나가 그대로 남는다")
        void sameDiscountOnSeveralLines_loadedOnceAndKeptOnOrder() {
            // namedDiscount()는 SeasonFixture로 mockPerformance의 getter를 부른다 — when()과 thenReturn() 사이에서
            // 부르면 Mockito가 진행 중인 스터빙을 다른 목 호출로 오인해 UnfinishedStubbingException을 던진다.
            Discount discount = namedDiscount(DISCOUNT_ID, "학생", DiscountType.PERCENT, "10");
            when(discountPort.findAllById(List.of(DISCOUNT_ID))).thenReturn(List.of(discount));

            purchaseV3(itemV3(1, DISCOUNT_ID), itemV3(1, DISCOUNT_ID));

            verify(discountPort).findAllById(List.of(DISCOUNT_ID));
            Order saved = savedOrder();
            assertThat(saved.getAppliedDiscountType()).isEqualTo(DiscountType.PERCENT);
            assertThat(saved.getAppliedDiscountValue()).isEqualTo("10");
            assertThat(orderDiscountName()).isEqualTo("학생");
            assertThat(saved.getDiscountAmount()).isEqualTo(10_000L);
        }

        @Test
        @DisplayName("같은 할인을 v1로 한 번에 사든 v3로 줄을 나눠 사든 총액이 같다(원 단위 미만 버림도 한 번)")
        void splittingLines_doesNotChangeTotal() {
            unitPrice = 1_001L;
            stubDiscount(DISCOUNT_ID, DiscountType.PERCENT, "50", false);

            long v1Total = ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(DISCOUNT_ID, 3L),
                    ReservationChannel.WEB).totalPrice();
            long v3Total = purchaseV3(itemV3(1, DISCOUNT_ID), itemV3(1, DISCOUNT_ID), itemV3(1, DISCOUNT_ID)).totalPrice();

            assertThat(v1Total).isEqualTo(1_501L); // 3,003 × 50% = 1,501.5 (줄마다 버리면 1,500)
            assertThat(v3Total).isEqualTo(v1Total);
        }

        @Test
        @DisplayName("줄 하나의 할인만 없어도 주문 전체를 거절하고 아무것도 쓰지 않는다")
        void oneMissingDiscount_rejectsWholeOrder() {
            // buildRealDiscount()도 SeasonFixture로 mockPerformance의 getter를 부른다 — 같은 이유로 when() 밖에서 먼저
            // 만들어 둔다(sameDiscountOnSeveralLines_loadedOnceAndKeptOnOrder 참고).
            Discount discount = buildRealDiscount(DISCOUNT_ID, DiscountType.PERCENT, "10");
            when(discountPort.findAllById(List.of(DISCOUNT_ID, OTHER_DISCOUNT_ID)))
                    .thenReturn(List.of(discount));

            assertThatThrownBy(() -> purchaseV3(itemV3(1, DISCOUNT_ID), itemV3(1, OTHER_DISCOUNT_ID)))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("할인 정보를 찾을 수 없습니다");

            verifyNoInteractions(orderStockPort);
        }

        @Test
        @DisplayName("회차와 다른 시즌의 할인이면 거절하고 아무것도 쓰지 않는다")
        void discountFromOtherSeason_rejected() {
            Discount discount = buildRealDiscount(DISCOUNT_ID, DiscountType.PERCENT, "10");
            ReflectionTestUtils.setField(discount, "season", season(1L));
            when(discountPort.findAllById(List.of(DISCOUNT_ID))).thenReturn(List.of(discount));
            PerformanceSeason ticketDateSeason = season(2L);
            when(mockTicketDate.getSeason()).thenReturn(ticketDateSeason);

            assertThatThrownBy(() -> purchaseV3(itemV3(1, DISCOUNT_ID)))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("해당 회차에 적용 가능한 할인이 아닙니다");

            verifyNoInteractions(orderStockPort);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  paymentKey(= PortOne paymentId) 발급
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("paymentKey 발급 — PaymentIdGenerator로 만든 값을 Order에 저장")
    class PaymentKeyIssuance {

        @Test
        @DisplayName("주문 생성 시 order.paymentKey에 \"-\" 없는 32자리 16진수 UUID 값이 채워진 채로 저장된다")
        void createOrder_assignsGeneratedPaymentKey() {
            ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 1L), ReservationChannel.WEB);

            ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
            verify(orderStockPort).insertOrderDeductingStock(captor.capture(), any(), anyList(), anyLong());
            assertThat(captor.getValue().getPaymentKey()).matches("[0-9a-f]{32}");
        }

        @Test
        @DisplayName("연속 생성 시 매번 다른 paymentKey가 발급된다 (UUID 기반)")
        void createOrder_generatesUniquePaymentKeyPerOrder() {
            ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 1L), ReservationChannel.WEB);
            ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 1L), ReservationChannel.WEB);

            ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
            verify(orderStockPort, times(2)).insertOrderDeductingStock(captor.capture(), any(), anyList(), anyLong());
            List<Order> saved = captor.getAllValues();
            assertThat(saved.get(0).getPaymentKey()).isNotEqualTo(saved.get(1).getPaymentKey());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  무료 주문(totalPrice=0) 즉시 확정
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("무료 주문 즉시 확정 — 결제 절차 없이 구매 시점에 SUCCESS로 확정")
    class FreeOrderAutoConfirm {

        @Test
        @DisplayName("티켓 가격이 0원(무료 티켓) → SUCCESS·paidAt이 채워진 채로 저장(즉시 확정)")
        void zeroPriceTicket_confirmsImmediately() {
            unitPrice = 0L;

            ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 1L), ReservationChannel.WEB);

            assertThat(savedOrder().getTicketOrderStatus()).isEqualTo(TicketOrderStatus.SUCCESS);
            assertThat(savedOrder().getPaidAt()).isNotNull();
        }

        @Test
        @DisplayName("유료 주문(totalPrice > 0) → PENDING, paidAt 없이 저장된다")
        void paidOrder_doesNotAutoConfirm() {
            ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 1L), ReservationChannel.WEB);

            assertThat(savedOrder().getTicketOrderStatus()).isEqualTo(TicketOrderStatus.PENDING);
            assertThat(savedOrder().getPaidAt()).isNull();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  재고 차감 위치 — 회차 행 잠금을 커밋 직전에만 쥐도록 마지막에 차감
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("재고 차감과 주문·회원 스냅샷·구매 로그 쓰기는 한 문장으로")
    class DeductLast {

        @Test
        @DisplayName("주문·회원 스냅샷·타입별 구매 로그·총 수량을 한 번의 호출로 넘기고, 돌려받은 id를 주문에 채운다")
        @SuppressWarnings("unchecked")
        void writesEverythingInOneCall() {
            TicketOrderTransactionService.Result result = ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 2L), ReservationChannel.WEB);

            ArgumentCaptor<Order> order = ArgumentCaptor.forClass(Order.class);
            ArgumentCaptor<OrderMemberSnapshot> snapshot = ArgumentCaptor.forClass(OrderMemberSnapshot.class);
            ArgumentCaptor<List<TicketPurChaseLog>> logs = ArgumentCaptor.forClass(List.class);
            verify(orderStockPort).insertOrderDeductingStock(order.capture(), snapshot.capture(), logs.capture(), eq(2L));
            verifyNoMoreInteractions(orderStockPort);

            assertThat(snapshot.getValue()).isNotNull();
            assertThat(logs.getValue()).singleElement().satisfies(log -> {
                assertThat(log.getTicketType()).isEqualTo(TicketType.NORMAL);
                assertThat(log.getUnitPrice()).isEqualTo(unitPrice);
                assertThat(log.getCount()).isEqualTo(2L);
            });
            assertThat(result.order()).isSameAs(order.getValue());
            assertThat(result.order().getOrderId()).isEqualTo(1L);
        }

        @Test
        @DisplayName("재고 부족(문장이 아무것도 쓰지 않음) → TicketException")
        void insufficientStock_throws() {
            when(orderStockPort.insertOrderDeductingStock(any(), any(), anyList(), anyLong()))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 3L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("잔여 티켓이 부족합니다");
        }

        @Test
        @DisplayName("유료인데 결제자 이름이 없으면 아무것도 저장·차감하지 않고 거절한다")
        void paidWithoutBuyerName_rejectsBeforeAnyWrite() {
            Member member = mockMember();
            when(member.getName()).thenReturn(null);

            assertThatThrownBy(() -> ticketOrderTransactionService.createOrderAndDeduct(
                    member, mockTicketDate, mockPerformance, prices(), buildRequest(null, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("구매자 이름과 휴대폰 번호가 필요");

            verify(orderStockPort, never()).insertOrderDeductingStock(any(), any(), anyList(), anyLong());
        }

        @Test
        @DisplayName("요청 타입의 단가가 없으면 TicketException, 저장·차감 없음")
        void unknownTicketType_rejectsBeforeAnyWrite() {
            assertThatThrownBy(() -> ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, Map.of(),
                    buildRequest(null, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("티켓 가격 정보를 찾을 수 없습니다");

            verify(orderStockPort, never()).insertOrderDeductingStock(any(), any(), anyList(), anyLong());
        }

        @Test
        @DisplayName("저장되는 주문은 호출부가 넘긴 회차·공연을 그대로 쓴다(다시 읽지 않음)")
        void usesGivenTicketDateAndPerformance() {
            ticketOrderTransactionService.createOrderAndDeduct(
                    mockMember(), mockTicketDate, mockPerformance, prices(), buildRequest(null, 1L), ReservationChannel.WEB);

            Order saved = savedOrder();
            assertThat(saved.getTicketDate()).isSameAs(mockTicketDate);
            assertThat(saved.getPerformance()).isSameAs(mockPerformance);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  헬퍼
    // ════════════════════════════════════════════════════════════════════

    /** 호출부(TicketPurchaseService)가 넘기는 타입별 단가 */
    private Map<String, Long> prices() {
        return Map.of(TicketType.NORMAL, unitPrice);
    }

    /** 주문은 한 번만 쓰인다 — 그때 넘긴 Order(상태·금액이 이미 채워진 것) */
    private Order savedOrder() {
        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderStockPort).insertOrderDeductingStock(captor.capture(), any(), anyList(), anyLong());
        return captor.getValue();
    }

    /** discountPort를 stub하여 할인 반환 */
    private void stubDiscount(Long id, DiscountType type, String value, boolean deleted) {
        Discount discount = buildRealDiscount(id, type, value);
        if (deleted) discount.softDelete();
        when(discountPort.findAllById(List.of(id))).thenReturn(List.of(discount));
    }

    private Discount namedDiscount(Long id, String name, DiscountType type, String value) {
        Discount discount = buildRealDiscount(id, type, value);
        discount.update(name, type, value);
        return discount;
    }

    private PerformanceSeason season(Long id) {
        PerformanceSeason season = PerformanceSeason.builder().performance(mockPerformance).seasonNo(1).build();
        ReflectionTestUtils.setField(season, "id", id);
        return season;
    }

    private TicketOrderTransactionService.Result purchaseV3(TicketPurchaseItemV3... items) {
        TicketPurchaseRequestV3 req = new TicketPurchaseRequestV3();
        ReflectionTestUtils.setField(req, "ticketDateId", TICKET_DATE_ID);
        ReflectionTestUtils.setField(req, "performanceId", PERFORMANCE_ID);
        ReflectionTestUtils.setField(req, "ticketItems", List.of(items));
        return ticketOrderTransactionService.createOrderAndDeduct(
                mockMember(), mockTicketDate, mockPerformance, prices(), req, ReservationChannel.WEB);
    }

    private TicketPurchaseItemV3 itemV3(long count, Long discountId) {
        TicketPurchaseItemV3 item = new TicketPurchaseItemV3();
        ReflectionTestUtils.setField(item, "ticketType", TicketType.NORMAL);
        ReflectionTestUtils.setField(item, "count", count);
        ReflectionTestUtils.setField(item, "discountId", discountId);
        return item;
    }

    @SuppressWarnings("unchecked")
    private List<TicketPurChaseLog> savedLogs() {
        ArgumentCaptor<List<TicketPurChaseLog>> captor = ArgumentCaptor.forClass(List.class);
        verify(orderStockPort).insertOrderDeductingStock(any(), any(), captor.capture(), anyLong());
        return captor.getValue();
    }

    /** 저장에 넘긴 구매 로그 순서로 조립한 주문 단위 할인명 — 주문 조회·메일이 보여 주는 값과 같은 규칙 */
    private String orderDiscountName() {
        return AppliedDiscountNames.join(savedLogs().stream()
                .map(log -> new AppliedDiscountNames.AppliedDiscount(
                        log.getAppliedDiscountType(), log.getAppliedDiscountValue(), log.getAppliedDiscountName())));
    }

    /** 같은 Performance 소속의 실제 Discount 객체 생성 */
    private Discount buildRealDiscount(Long id, DiscountType type, String value) {
        Discount d = Discount.builder()
                .season(SeasonFixture.first(mockPerformance))   // PERFORMANCE_ID와 동일한 공연
                .discountType(type)
                .discountValue(value)
                .build();
        ReflectionTestUtils.setField(d, "id", id);
        return d;
    }

    /** genreAssociations가 빈 리스트로 스텁된 Member — OrderMemberSnapshot.of() NPE 방지 */
    private Member mockMember() {
        Member member = mock(Member.class);
        when(member.getGenreAssociations()).thenReturn(List.of());
        // 유료 주문은 결제자 이름/휴대폰이 필수 — 값이 없는 경우는 별도 테스트에서 검증한다
        lenient().when(member.getName()).thenReturn("결제자");
        lenient().when(member.getPhoneNumber()).thenReturn("01012345678");
        return member;
    }

    /** ticketDateId, discountId, count로 구성된 구매 요청 */
    private TicketPurchaseRequest buildRequest(Long discountId, long count) {
        TicketPurchaseItem item = new TicketPurchaseItem();
        ReflectionTestUtils.setField(item, "ticketType", TicketType.NORMAL);
        ReflectionTestUtils.setField(item, "count", count);

        TicketPurchaseRequest req = new TicketPurchaseRequest();
        ReflectionTestUtils.setField(req, "ticketDateId", TICKET_DATE_ID);
        ReflectionTestUtils.setField(req, "performanceId", 10L);
        ReflectionTestUtils.setField(req, "ticketItems", List.of(item));
        ReflectionTestUtils.setField(req, "discountId", discountId);
        return req;
    }
}

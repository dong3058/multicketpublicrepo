package com.yeogong.demo.ticket.service;

import com.yeogong.demo.ticket.port.TicketInfoPort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.exception.AccessForbiddenException;
import com.yeogong.demo.exception.IdentityVerificationRequiredException;
import com.yeogong.demo.exception.PurchaseEligibilityException;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.pending.PendingOrderQueueProducer;
import com.yeogong.demo.payment.service.PortOneAvailabilityGuard;
import com.yeogong.demo.redis.service.TicketOrderCacheService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.dto.TicketPurchaseItem;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequest;
import com.yeogong.demo.ticket.dto.TicketPurchaseResponse;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.ticket.exception.TicketException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * TicketPurchaseService 단위 테스트.
 *
 * <h3>분산락 제거 이후의 동시성 전략</h3>
 * <p>{@code TicketPurchaseService}는 더 이상 Redisson 분산락을 쓰지 않는다 — 회차 단위 동시 몰림은
 * {@code RateLimitPolicy.TICKET_PURCHASE}(전역 버킷, {@link com.yeogong.demo.security.filter.RateLimitFilterTest} /
 * {@link com.yeogong.demo.security.filter.RateLimitPolicyTest} 참고)가, 초과판매 방지는
 * {@code TicketOrderTransactionService.createOrderAndDeduct()}의 원자적 DB 쿼리가 각각 담당한다.
 * 이 테스트는 그 트랜잭션 서비스를 mock으로 둔 채, {@code purchase()}에 남은 사전 검증 로직
 * (부문별 private validate 메서드)만 검증한다.</p>
 *
 * <h3>검증 항목</h3>
 * <ul>
 *   <li>구매 성공 → OrderCache 적재</li>
 *   <li>재고 부족(트랜잭션 서비스가 던짐) → TicketException, OrderCache 미적재</li>
 *   <li>지난 공연 날짜 → TicketException, 재고 차감 없음</li>
 *   <li>빈 구매 항목 / 수량 0 이하 → TicketException, DB 조회조차 없음</li>
 *   <li>존재하지 않는 티켓 타입 → TicketException, 재고 차감 없음</li>
 *   <li>예매 마감 시간(limitTime) / 인당 최대 수량(maxReservationPerPerson) 경계값</li>
 *   <li>PortOne 서킷브레이커 게이트가 가장 먼저 막는지</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketPurchaseConsistencyTest {

    @Mock private TicketDatePort ticketDatePort;
    @Mock private TicketInfoPort ticketInfoPort;
    @Mock private TicketOrderTransactionService ticketOrderTransactionService;
    @Mock private TicketOrderCacheService       ticketOrderCacheService;
    @Mock private MemberService                 memberService;
    /** 기본(스텁 안 함)이면 void 메서드라 아무것도 안 던짐 — 서킷브레이커 CLOSED 상황과 동일하게 취급된다. */
    @Mock private PortOneAvailabilityGuard      portOneAvailabilityGuard;
    @Mock private PendingOrderQueueProducer     pendingOrderQueueProducer;
    /** 실제 락 — mock이면 람다(createOrderAndDeduct 호출)가 실행되지 않는다. */
    @Spy  private MemberPurchaseLock            memberPurchaseLock = new MemberPurchaseLock();

    @InjectMocks
    private TicketPurchaseService ticketPurchaseService;

    // ── 공통 픽스처 ──────────────────────────────────────────────────
    private static final Long TICKET_DATE_ID = 1L;
    private static final Long PERFORMANCE_ID = 10L;
    private static final Long SEASON_ID = 100L;

    private TicketDate  mockTicketDate;
    // 티켓 종류는 회차가 속한 시즌 기준으로 검증된다.
    private PerformanceSeason season;
    private Performance dateOwner;
    private Member      mockMember;
    private Performance noLimitPerformance;

    @BeforeEach
    void setUp() {
        season = mock(PerformanceSeason.class);
        lenient().when(season.getId()).thenReturn(SEASON_ID);

        // TicketDate — 미래 날짜 (구매 가능)
        mockTicketDate = mock(TicketDate.class);
        when(mockTicketDate.getEnableDate()).thenReturn(LocalDateTime.now().plusDays(7));
        lenient().when(mockTicketDate.getSeason()).thenReturn(season);
        // 회차가 요청의 공연(PERFORMANCE_ID)에 속한다고 본다 — 불일치 케이스는 별도 테스트에서 덮어쓴다
        dateOwner = mock(Performance.class);
        lenient().when(dateOwner.getId()).thenReturn(PERFORMANCE_ID);
        lenient().when(mockTicketDate.getPerformance()).thenReturn(dateOwner);

        // Member
        mockMember = mock(Member.class);
        when(mockMember.getId()).thenReturn(99L);

        // Performance (limitTime 없음 — 기본 픽스처)
        noLimitPerformance = buildPerformance(null);
    }

    // ── 공통 헬퍼 ────────────────────────────────────────────────────

    // 서비스는 회차와 그 공연을 한 번에 읽는다(findWithPerformanceById) — 테스트가 회차·공연을 어떤 순서로
    // 주든 회차의 공연이 그 공연이 되도록 둘을 이어 준다.
    private TicketDate  givenDate;
    private Performance givenPerf;

    private void givenTicketDate(TicketDate ticketDate) {
        givenDate = ticketDate;
        when(ticketDatePort.findWithPerformanceById(TICKET_DATE_ID)).thenReturn(Optional.of(ticketDate));
        linkDateToPerformance();
    }

    private void givenPerformance(Performance performance) {
        givenPerf = performance;
        linkDateToPerformance();
    }

    private void linkDateToPerformance() {
        if (givenDate != null && givenPerf != null) {
            when(givenDate.getPerformance()).thenReturn(givenPerf);
        }
    }

    /** 기본 구매 요청: 지정 타입 qty장 */
    private TicketPurchaseRequest buildRequest(TicketType type, long qty) {
        TicketPurchaseItem item = new TicketPurchaseItem();
        ReflectionTestUtils.setField(item, "ticketType", type);
        ReflectionTestUtils.setField(item, "count", qty);
        TicketPurchaseRequest req = new TicketPurchaseRequest();
        ReflectionTestUtils.setField(req, "ticketDateId",  TICKET_DATE_ID);
        ReflectionTestUtils.setField(req, "performanceId", PERFORMANCE_ID);
        ReflectionTestUtils.setField(req, "ticketItems",   List.of(item));
        return req;
    }

    /** limitTime을 지정한 공연 픽스처 */
    private Performance buildPerformance(Integer limitTime) {
        Performance perf = Performance.builder()
                .title("테스트 공연")
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(30))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(false)
                .build();
        ReflectionTestUtils.setField(perf, "id", PERFORMANCE_ID);
        ReflectionTestUtils.setField(perf, "ticketAmount", 100L);
        if (limitTime != null) {
            perf.updateLimitTime(limitTime);
        }
        return perf;
    }

    /** limitTime + maxReservationPerPerson을 지정한 공연 픽스처 */
    private Performance buildPerformanceWithMax(Integer limitTime, Integer maxPerPerson) {
        Performance perf = buildPerformance(limitTime);
        perf.updateInquiryInfo(null, maxPerPerson);
        return perf;
    }

    /** 빈 items 요청 */
    private TicketPurchaseRequest buildEmptyRequest() {
        TicketPurchaseRequest req = new TicketPurchaseRequest();
        ReflectionTestUtils.setField(req, "ticketDateId",  TICKET_DATE_ID);
        ReflectionTestUtils.setField(req, "performanceId", PERFORMANCE_ID);
        ReflectionTestUtils.setField(req, "ticketItems",   List.of());
        return req;
    }

    /** DB 의존성 기본 스텁 (NORMAL 타입, limitTime 없는 공연) */
    private void stubDbDependencies() {
        givenTicketDate(mockTicketDate);
        givenPerformance(noLimitPerformance);
        TicketInfo mockInfo = mock(TicketInfo.class);
        when(mockInfo.getTicketType()).thenReturn(TicketType.NORMAL);
        when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(mockInfo));
    }

    // ════════════════════════════════════════════════════════════════════
    //  구매 성공 / 캐시 적재 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("구매 성공")
    class PurchaseSuccessTests {

        @Test
        @DisplayName("재고 충분 → 구매 성공, OrderCache 적재 1회, PENDING 만료 큐 적재 1회")
        void purchase_sufficientStock_succeedsAndCachesOrder() {
            // given
            stubDbDependencies();
            when(memberService.securityMemberRead()).thenReturn(mockMember);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(1L);
            when(mockOrder.getPaymentKey()).thenReturn("payment-1");
            when(mockOrder.getTicketDate()).thenReturn(mock(TicketDate.class));

            TicketOrderTransactionService.Result result =
                    new TicketOrderTransactionService.Result(mockOrder, 50_000L);
            when(ticketOrderTransactionService.createOrderAndDeduct(
                    eq(mockMember), any(), any(), any(), any(), any())).thenReturn(result);

            // when
            TicketPurchaseResponse response =
                    ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB);

            // then
            assertThat(response.getPaymentId()).isEqualTo("payment-1");
            verify(ticketOrderCacheService, times(1)).setPurchaseToken("payment-1");
            // 유료 주문은 PENDING 만료 처리(메인 경로)를 위해 delayed queue에 적재된다
            verify(pendingOrderQueueProducer, times(1)).offer(1L);
            // 주문 생성은 회원 id 키의 락 안에서 실행된다
            verify(memberPurchaseLock).executeWithLock(eq(99L), any());
        }

        @Test
        @DisplayName("응답의 paymentId는 order.getPaymentKey() 값을 그대로 담는다 " +
                "(클라이언트가 PortOne.requestPayment()에 그대로 넘겨야 하는 값)")
        void purchase_response_carriesOrderPaymentKeyAsPaymentId() {
            // given
            stubDbDependencies();
            when(memberService.securityMemberRead()).thenReturn(mockMember);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(1L);
            when(mockOrder.getTicketDate()).thenReturn(mock(TicketDate.class));
            when(mockOrder.getPaymentKey()).thenReturn("order-fixed-test-uuid");

            TicketOrderTransactionService.Result result =
                    new TicketOrderTransactionService.Result(mockOrder, 50_000L);
            when(ticketOrderTransactionService.createOrderAndDeduct(
                    eq(mockMember), any(), any(), any(), any(), any())).thenReturn(result);

            // when
            TicketPurchaseResponse response =
                    ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB);

            // then
            assertThat(response.getPaymentId()).isEqualTo("order-fixed-test-uuid");
        }

        @Test
        @DisplayName("무료 주문(totalPrice=0) → 결제 세션 토큰 발급 생략, 응답 status는 SUCCESS")
        void purchase_freeOrder_skipsPurchaseTokenAndReturnsSuccessStatus() {
            // given
            stubDbDependencies();
            when(memberService.securityMemberRead()).thenReturn(mockMember);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(3L);
            when(mockOrder.getPaymentKey()).thenReturn("payment-3");
            when(mockOrder.getTicketOrderStatus()).thenReturn(com.yeogong.demo.payment.entity.TicketOrderStatus.SUCCESS);

            TicketOrderTransactionService.Result result =
                    new TicketOrderTransactionService.Result(mockOrder, 0L);
            when(ticketOrderTransactionService.createOrderAndDeduct(
                    eq(mockMember), any(), any(), any(), any(), any())).thenReturn(result);

            // when
            TicketPurchaseResponse response =
                    ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB);

            // then
            assertThat(response.getPaymentId()).isEqualTo("payment-3");
            assertThat(response.getStatus()).isEqualTo(com.yeogong.demo.payment.entity.TicketOrderStatus.SUCCESS);
            verify(ticketOrderCacheService, never()).setPurchaseToken(anyString());
            // 무료 주문은 이미 SUCCESS로 확정되어 있어 만료시킬 PENDING 상태가 없으므로 큐 적재도 생략된다
            verify(pendingOrderQueueProducer, never()).offer(anyLong());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  구매 실패 — 사전 검증
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("구매 실패 — 사전 검증")
    class PurchaseValidationTests {

        @Test
        @DisplayName("구매 항목 없음 → TicketException, DB 조회조차 없음")
        void purchase_emptyItems_throwsBeforeDbAccess() {
            // when / then: items 검사가 DB 조회보다 먼저 수행됨
            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildEmptyRequest(), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("구매 항목이 비어 있습니다");

            verifyNoInteractions(ticketDatePort, ticketOrderTransactionService);
        }

        @Test
        @DisplayName("구매 수량 0 이하 → TicketException, DB 조회조차 없음")
        void purchase_nonPositiveCount_throwsBeforeDbAccess() {
            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 0L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("구매 수량은 1 이상이어야 합니다");

            verifyNoInteractions(ticketDatePort, ticketOrderTransactionService);
        }

        @Test
        @DisplayName("재고 부족 → TicketException, OrderCache 미적재 (수량 정합성 유지)")
        void purchase_insufficientStock_throwsAndNoCacheWrite() {
            // given
            stubDbDependencies();
            when(memberService.securityMemberRead()).thenReturn(mockMember);
            when(ticketOrderTransactionService.createOrderAndDeduct(any(), any(), any(), any(), any(), any()))
                    .thenThrow(new TicketException("잔여 티켓이 부족합니다. (요청=5)"));

            // when / then
            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 5L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("잔여 티켓이 부족합니다");

            verify(ticketOrderCacheService, never()).setPurchaseToken(anyString());
        }

        @Test
        @DisplayName("KOPIS 연동 공연(kopisId 있음) → TicketException, 재고 차감 없음")
        void purchase_kopisPerformance_throwsBeforeDeduction() {
            ReflectionTestUtils.setField(noLimitPerformance, "kopisId", "PF123456");
            givenTicketDate(mockTicketDate);
            givenPerformance(noLimitPerformance);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("KOPIS 연동 공연");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("예매 오픈 일시 전 → TicketException, 재고 차감 없음")
        void purchase_beforeTicketOpenDate_throwsBeforeDeduction() {
            ReflectionTestUtils.setField(noLimitPerformance, "ticketOpenDate", LocalDateTime.now().plusHours(1));
            givenTicketDate(mockTicketDate);
            givenPerformance(noLimitPerformance);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("예매 오픈 전");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("ticketDateId가 요청 performanceId의 회차가 아니면 → TicketException, 재고 차감 없음")
        void purchase_ticketDateOfOtherPerformance_throwsBeforeDeduction() {
            Performance otherOwner = mock(Performance.class);
            when(otherOwner.getId()).thenReturn(PERFORMANCE_ID + 1);
            when(mockTicketDate.getPerformance()).thenReturn(otherOwner);
            when(ticketDatePort.findWithPerformanceById(TICKET_DATE_ID)).thenReturn(Optional.of(mockTicketDate));

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("해당 공연의 회차가 아닙니다");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("같은 타입 단가 행이 여러 개면 삭제되지 않은 행의 단가를 트랜잭션에 넘긴다")
        void purchase_duplicateTicketInfo_passesActivePrice() {
            givenTicketDate(mockTicketDate);
            givenPerformance(noLimitPerformance);
            when(memberService.securityMemberRead()).thenReturn(mockMember);
            TicketInfo deleted = mock(TicketInfo.class);
            when(deleted.getTicketType()).thenReturn(TicketType.NORMAL);
            when(deleted.isDeleted()).thenReturn(true);
            when(deleted.getPrice()).thenReturn(1L);
            TicketInfo active = mock(TicketInfo.class);
            when(active.getTicketType()).thenReturn(TicketType.NORMAL);
            when(active.isDeleted()).thenReturn(false);
            when(active.getPrice()).thenReturn(50_000L);
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(deleted, active));

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(1L);
            when(mockOrder.getPaymentKey()).thenReturn("payment-1");
            when(mockOrder.getTicketDate()).thenReturn(mockTicketDate);
            when(ticketOrderTransactionService.createOrderAndDeduct(any(), any(), any(), any(), any(), any()))
                    .thenReturn(new TicketOrderTransactionService.Result(mockOrder, 50_000L));

            ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB);

            verify(ticketOrderTransactionService).createOrderAndDeduct(
                    eq(mockMember), eq(mockTicketDate), eq(noLimitPerformance),
                    eq(java.util.Map.of(TicketType.NORMAL, 50_000L)), any(), eq(ReservationChannel.WEB));
        }

        @Test
        @DisplayName("지난 공연 날짜 → TicketException, 재고 차감 없음")
        void purchase_pastEnableDate_throwsBeforeDeduction() {
            // given: enableDate 가 과거
            TicketDate pastDate = mock(TicketDate.class);
            when(pastDate.getEnableDate()).thenReturn(LocalDateTime.now().minusDays(1));
            lenient().when(pastDate.getSeason()).thenReturn(season);
            lenient().when(pastDate.getPerformance()).thenReturn(dateOwner);
            givenTicketDate(pastDate);
            givenPerformance(noLimitPerformance);
            TicketInfo info = mock(TicketInfo.class);
            when(info.getTicketType()).thenReturn(TicketType.NORMAL);
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(info));

            // when / then
            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("이미 지난 공연 날짜");

            // 재고 차감 트랜잭션 서비스 미호출
            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("회차가 속한 시즌의 예매 가능 일자 전이면 TicketException, 재고 차감 없음")
        void purchase_beforeSeasonTicketOpen_throwsBeforeDeduction() {
            when(season.getTicketOpenDate()).thenReturn(LocalDateTime.now().plusDays(1));
            givenTicketDate(mockTicketDate);
            givenPerformance(noLimitPerformance);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("아직 예매가 시작되지 않은 회차");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("존재하지 않는 티켓 타입 → TicketException, 재고 차감 없음")
        void purchase_unknownTicketType_throwsBeforeDeduction() {
            // given: 티켓 타입 목록에 NORMAL이 없음(비어 있음)
            givenTicketDate(mockTicketDate);
            givenPerformance(noLimitPerformance);
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of());

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("해당 티켓 타입이 존재하지 않습니다");

            verifyNoInteractions(ticketOrderTransactionService);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  순차 구매 — 티켓 수량 정합성(트랜잭션 서비스 mock 기준)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("순차 구매 — 티켓 수량 정합성")
    class SequentialPurchaseTests {

        @Test
        @DisplayName("첫 번째 성공, 두 번째 재고 부족 — 캐시는 1건만 적재")
        void purchase_twoRequests_firstSucceedsSecondFails() {
            // given
            stubDbDependencies();
            when(memberService.securityMemberRead()).thenReturn(mockMember);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(1L);
            when(mockOrder.getPaymentKey()).thenReturn("payment-1");
            when(mockOrder.getTicketDate()).thenReturn(mock(TicketDate.class));
            TicketOrderTransactionService.Result successResult =
                    new TicketOrderTransactionService.Result(mockOrder, 50_000L);

            // 첫 번째 호출: 재고 차감 성공, 두 번째 호출: 재고 부족
            when(ticketOrderTransactionService.createOrderAndDeduct(any(), any(), any(), any(), any(), any()))
                    .thenReturn(successResult)
                    .thenThrow(new TicketException("잔여 티켓이 부족합니다. (요청=1)"));

            // when: 첫 번째 구매 성공
            TicketPurchaseResponse response =
                    ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB);
            assertThat(response.getPaymentId()).isEqualTo("payment-1");

            // when: 두 번째 구매 실패 (재고 부족)
            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("잔여 티켓이 부족합니다");

            // then: 토큰은 성공한 구매 1건만 저장
            verify(ticketOrderCacheService, times(1)).setPurchaseToken(anyString());
        }

        @Test
        @DisplayName("복수 수량 구매 성공 시 정확한 paymentId 반환")
        void purchase_multipleQuantity_succeedsAndReturnsPaymentId() {
            // given
            stubDbDependencies();
            when(memberService.securityMemberRead()).thenReturn(mockMember);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(3L);
            when(mockOrder.getPaymentKey()).thenReturn("payment-3");
            when(mockOrder.getTicketDate()).thenReturn(mock(TicketDate.class));

            long unitPrice    = 30_000L;
            long qty          = 3L;
            long expectedTotal = unitPrice * qty; // 90_000

            TicketOrderTransactionService.Result result =
                    new TicketOrderTransactionService.Result(mockOrder, expectedTotal);
            when(ticketOrderTransactionService.createOrderAndDeduct(any(), any(), any(), any(), any(), any()))
                    .thenReturn(result);

            // when
            TicketPurchaseResponse response = ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, qty), ReservationChannel.WEB);

            // then
            assertThat(response.getPaymentId()).isEqualTo("payment-3");
            verify(ticketOrderCacheService, times(1)).setPurchaseToken("payment-3");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  예매 마감 시간(limitTime) 차단 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("예매 마감 시간(limitTime) 차단")
    class LimitTimeTests {

        @Test
        @DisplayName("limitTime=30, 공연 60분 전 → 아직 예매 가능 → 구매 성공")
        void purchase_beforeLimitTime_succeeds() {
            // enableDate = now + 60min, limitTime = 30 → now < (now+60min - 30min) → 허용
            TicketDate futureDate = mock(TicketDate.class);
            when(futureDate.getEnableDate()).thenReturn(LocalDateTime.now().plusMinutes(60));
            lenient().when(futureDate.getSeason()).thenReturn(season);
            lenient().when(futureDate.getPerformance()).thenReturn(dateOwner);
            givenTicketDate(futureDate);
            givenPerformance(noLimitPerformance);
            TicketInfo info = mock(TicketInfo.class);
            when(info.getTicketType()).thenReturn(TicketType.NORMAL);
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(info));
            when(memberService.securityMemberRead()).thenReturn(mockMember);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(1L);
            when(mockOrder.getPaymentKey()).thenReturn("payment-1");
            when(ticketOrderTransactionService.createOrderAndDeduct(any(), any(), any(), any(), any(), any()))
                    .thenReturn(new TicketOrderTransactionService.Result(mockOrder, 50_000L));

            TicketPurchaseResponse response = ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB);

            assertThat(response.getPaymentId()).isEqualTo("payment-1");
        }

        @Test
        @DisplayName("limitTime=30, 공연 10분 전 → 마감 초과 → TicketException, 재고 차감 없음")
        void purchase_afterLimitTime_throwsTicketException() {
            // enableDate = now + 10min, limitTime = 30 → now >= (now+10min - 30min) → 차단
            Performance perfWithLimit = buildPerformance(30);
            givenPerformance(perfWithLimit);

            TicketDate soonDate = mock(TicketDate.class);
            when(soonDate.getEnableDate()).thenReturn(LocalDateTime.now().plusMinutes(10));
            lenient().when(soonDate.getSeason()).thenReturn(season);
            lenient().when(soonDate.getPerformance()).thenReturn(dateOwner);
            givenTicketDate(soonDate);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("예매 마감 시간이 지났습니다")
                    .hasMessageContaining("30분 전까지만");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("limitTime=null → 제한 없음, 공연 1분 전에도 구매 가능")
        void purchase_nullLimitTime_noRestriction() {
            // limitTime null → 차단 로직 완전 미동작
            TicketDate nearDate = mock(TicketDate.class);
            when(nearDate.getEnableDate()).thenReturn(LocalDateTime.now().plusMinutes(1));
            lenient().when(nearDate.getSeason()).thenReturn(season);
            lenient().when(nearDate.getPerformance()).thenReturn(dateOwner);
            givenTicketDate(nearDate);
            givenPerformance(noLimitPerformance);
            TicketInfo info = mock(TicketInfo.class);
            when(info.getTicketType()).thenReturn(TicketType.NORMAL);
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(info));
            when(memberService.securityMemberRead()).thenReturn(mockMember);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(2L);
            when(mockOrder.getPaymentKey()).thenReturn("payment-2");
            when(ticketOrderTransactionService.createOrderAndDeduct(any(), any(), any(), any(), any(), any()))
                    .thenReturn(new TicketOrderTransactionService.Result(mockOrder, 50_000L));

            TicketPurchaseResponse response = ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB);

            assertThat(response.getPaymentId()).isEqualTo("payment-2");
        }

        @Test
        @DisplayName("limitTime=60, 공연 30분 전 → 마감 초과 → 재고 차감·캐시 미호출")
        void purchase_afterLimitTime_noDeduction() {
            // enableDate = now + 30min, limitTime = 60 → now >= (now+30min - 60min) = now-30min → 차단
            Performance perfWithLimit = buildPerformance(60);
            givenPerformance(perfWithLimit);

            TicketDate soonDate = mock(TicketDate.class);
            when(soonDate.getEnableDate()).thenReturn(LocalDateTime.now().plusMinutes(30));
            lenient().when(soonDate.getSeason()).thenReturn(season);
            lenient().when(soonDate.getPerformance()).thenReturn(dateOwner);
            givenTicketDate(soonDate);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("예매 마감 시간이 지났습니다");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("limitTime=30, 공연 시작 정확히 30분 전 → 경계값: 구매 불가")
        void purchase_exactlyAtLimitTimeBoundary_throwsTicketException() {
            // now = enableDate - 30min → !now.isBefore(now) = true → 차단
            Performance perfWithLimit = buildPerformance(30);
            givenPerformance(perfWithLimit);

            TicketDate boundaryDate = mock(TicketDate.class);
            when(boundaryDate.getEnableDate()).thenReturn(LocalDateTime.now().plusMinutes(30));
            lenient().when(boundaryDate.getSeason()).thenReturn(season);
            lenient().when(boundaryDate.getPerformance()).thenReturn(dateOwner);
            givenTicketDate(boundaryDate);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("예매 마감 시간이 지났습니다");

            verifyNoInteractions(ticketOrderTransactionService);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  인당 최대 예매수(maxReservationPerPerson) 검증
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("인당 최대 예매수(maxReservationPerPerson) 검증")
    class MaxReservationPerPersonTests {

        @Test
        @DisplayName("maxReservationPerPerson=4, 요청 수량 5 → TicketException, 재고 차감 없음")
        void purchase_exceedsMaxReservation_throwsTicketException() {
            Performance perf = buildPerformanceWithMax(null, 4);
            givenPerformance(perf);
            givenTicketDate(mockTicketDate);
            TicketInfo info = mock(TicketInfo.class);
            when(info.getTicketType()).thenReturn(TicketType.NORMAL);
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(info));

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 5L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("인당 최대 예매 수량을 초과")
                    .hasMessageContaining("최대 4매")
                    .hasMessageContaining("요청 5매");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("maxReservationPerPerson=4, 요청 수량 4 → 경계값: 구매 성공")
        void purchase_exactlyAtMaxReservation_succeeds() {
            Performance perf = buildPerformanceWithMax(null, 4);
            givenPerformance(perf);
            givenTicketDate(mockTicketDate);
            TicketInfo info = mock(TicketInfo.class);
            when(info.getTicketType()).thenReturn(TicketType.NORMAL);
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(info));
            when(memberService.securityMemberRead()).thenReturn(mockMember);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(1L);
            when(mockOrder.getPaymentKey()).thenReturn("payment-1");
            when(ticketOrderTransactionService.createOrderAndDeduct(any(), any(), any(), any(), any(), any()))
                    .thenReturn(new TicketOrderTransactionService.Result(mockOrder, 200_000L));

            TicketPurchaseResponse response = ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 4L), ReservationChannel.WEB);

            assertThat(response.getPaymentId()).isEqualTo("payment-1");
        }

        @Test
        @DisplayName("maxReservationPerPerson=null → 수량 제한 없음, 대량 구매도 통과")
        void purchase_nullMaxReservation_noRestriction() {
            Performance perf = buildPerformanceWithMax(null, null);
            givenPerformance(perf);
            givenTicketDate(mockTicketDate);
            TicketInfo info = mock(TicketInfo.class);
            when(info.getTicketType()).thenReturn(TicketType.NORMAL);
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(info));
            when(memberService.securityMemberRead()).thenReturn(mockMember);

            Order mockOrder = mock(Order.class);
            when(mockOrder.getOrderId()).thenReturn(2L);
            when(mockOrder.getPaymentKey()).thenReturn("payment-2");
            when(ticketOrderTransactionService.createOrderAndDeduct(any(), any(), any(), any(), any(), any()))
                    .thenReturn(new TicketOrderTransactionService.Result(mockOrder, 500_000L));

            TicketPurchaseResponse response = ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 100L), ReservationChannel.WEB);

            assertThat(response.getPaymentId()).isEqualTo("payment-2");
        }

    }

    // ════════════════════════════════════════════════════════════════════
    //  PortOne 서킷브레이커 게이트 — purchase() 맨 위에서 막는지
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("PortOneAvailabilityGuard — 서킷브레이커 게이트")
    class PortOneCircuitBreakerGateTests {

        @Test
        @DisplayName("게이트가 막으면 즉시 전파, DB 조회조차 없음 (무료 공연도 함께 막힘)")
        void purchase_gateBlocks_throwsImmediately_neverAttemptsDbAccess() {
            // given
            doThrow(new TicketException("결제 서비스가 일시적으로 원활하지 않습니다. 잠시 후 다시 시도해주세요."))
                    .when(portOneAvailabilityGuard).assertAvailable();

            // when / then
            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("일시적으로 원활하지 않습니다");

            // items 비어있는지 검사보다도 먼저 막히므로, DB 조회 자체가 없어야 한다
            verifyNoInteractions(ticketDatePort, ticketOrderTransactionService);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  연령 제한 — validateAgeLimit (모든 회원 유형 대상)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("연령 제한 공연 구매 자격")
    class AgeLimitTests {

        private final LocalDate today = LocalDate.now();

        private void givenAgeLimit(Integer ageLimit) {
            ReflectionTestUtils.setField(noLimitPerformance, "ageLimit", ageLimit);
            givenTicketDate(mockTicketDate);
            givenPerformance(noLimitPerformance);
        }

        private void givenMember(Boolean authCheck, Integer year, Integer month, Integer day) {
            when(mockMember.getAuthCheck()).thenReturn(authCheck);
            when(mockMember.getYear()).thenReturn(year);
            when(mockMember.getMonth()).thenReturn(month);
            when(mockMember.getDay()).thenReturn(day);
            when(memberService.securityMemberRead()).thenReturn(mockMember);
        }

        @Test
        @DisplayName("ageLimit=0(전체관람가) + 본인인증 안 한 회원 → 연령 검사에 걸리지 않는다")
        void ageLimitZero_unverified_notBlockedByAgeCheck() {
            givenAgeLimit(0);
            givenMember(false, null, null, null);
            // 연령 검사만 통과했는지 보면 되므로, 그 다음 검증(티켓 타입 조회)에서 멈추게 둔다
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of());

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isNotInstanceOfAny(IdentityVerificationRequiredException.class, AccessForbiddenException.class);
        }

        @Test
        @DisplayName("연령 제한 공연 + 본인인증 안 한 회원 → IdentityVerificationRequiredException, 재고 차감 없음")
        void ageLimited_unverified_throws() {
            givenAgeLimit(19);
            givenMember(false, today.getYear() - 30, 1, 1);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(IdentityVerificationRequiredException.class)
                    .hasMessage("연령 제한 공연은 본인인증 후 예매할 수 있습니다");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("19세 공연 + 본인인증은 했지만 출생연도 없음 → IdentityVerificationRequiredException")
        void ageLimited_birthYearMissing_throws() {
            givenAgeLimit(19);
            givenMember(true, null, null, null);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(IdentityVerificationRequiredException.class)
                    .hasMessage("생년월일 정보가 없습니다. 본인인증을 다시 진행해주세요");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("19세 공연은 연 나이 기준 — 올해-19년생은 생일이 12월 31일이어도 통과")
        void ageLimit19_bornThisYearMinus19_passesRegardlessOfBirthday() {
            givenAgeLimit(19);
            givenMember(true, today.getYear() - 19, 12, 31);
            // 연령 검사만 통과했는지 보면 되므로, 그 다음 검증(티켓 타입 조회)에서 멈추게 둔다
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of());

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isNotInstanceOfAny(IdentityVerificationRequiredException.class, AccessForbiddenException.class);
        }

        @Test
        @DisplayName("19세 공연 + 올해-18년생(창작자 등) → PurchaseEligibilityException(AGE_RESTRICTED), 재고 차감 없음")
        void ageLimit19_bornThisYearMinus18_throws() {
            givenAgeLimit(19);
            givenMember(true, today.getYear() - 18, 1, 1);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOfSatisfying(PurchaseEligibilityException.class,
                            e -> assertThat(e.getCode()).isEqualTo(PurchaseEligibilityException.AGE_RESTRICTED))
                    .hasMessage("관람 가능한 연령이 아닙니다 (19세 이상)");

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("관객 + 본인인증 안 함 → 창작자와 같은 428(IdentityVerificationRequiredException)")
        void audience_unverified_throwsIdentityVerificationRequired() {
            givenAgeLimit(19);
            givenMember(false, null, null, null);
            when(mockMember.getMemberType()).thenReturn(MemberType.AUDIENCE);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOf(IdentityVerificationRequiredException.class);

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("관객 + 연령 미달 → 창작자와 같은 PurchaseEligibilityException(AGE_RESTRICTED)")
        void audience_underAge_throwsAgeRestricted() {
            givenAgeLimit(19);
            givenMember(true, today.getYear() - 18, 1, 1);
            when(mockMember.getMemberType()).thenReturn(MemberType.AUDIENCE);

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isInstanceOfSatisfying(PurchaseEligibilityException.class,
                            e -> assertThat(e.getCode()).isEqualTo(PurchaseEligibilityException.AGE_RESTRICTED));

            verifyNoInteractions(ticketOrderTransactionService);
        }

        @Test
        @DisplayName("19세 미만 연령 제한(만 15세) + 본인인증 안 한 회원 → 생년월일 확인 없이 연령 검사 통과")
        void ageLimit15_unverified_notBlockedByAgeCheck() {
            givenAgeLimit(15);
            givenMember(false, null, null, null);
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of());

            assertThatThrownBy(() -> ticketPurchaseService.purchase(buildRequest(TicketType.NORMAL, 1L), ReservationChannel.WEB))
                    .isNotInstanceOfAny(IdentityVerificationRequiredException.class, AccessForbiddenException.class);
        }
    }
}

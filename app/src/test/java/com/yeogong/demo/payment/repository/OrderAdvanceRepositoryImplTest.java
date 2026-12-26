package com.yeogong.demo.payment.repository;

import org.springframework.test.context.ActiveProfiles;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import com.yeogong.demo.creator.dto.CreatorReservationDto;
import com.yeogong.demo.creator.dto.ReservationOrderAggDto;
import com.yeogong.demo.creator.dto.ReservationSessionSummaryDto;
import com.yeogong.demo.creator.dto.ReservationSummaryDto;
import com.yeogong.demo.creator.dto.SessionOccupancyDto;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.dto.OrderListDto;
import com.yeogong.demo.payment.dto.OrderListFilter;
import com.yeogong.demo.payment.dto.ResponseOrderDto;
import com.yeogong.demo.payment.dto.TicketInfoDtos;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;


import com.yeogong.demo.settlement.dto.SettlementOrderAggDto;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OrderAdvanceRepositoryImpl#getOrderList} 실제 쿼리 검증.
 *
 * <ul>
 *   <li>실 PostgreSQL 사용 (Replace.NONE) — application-test.yaml 기반</li>
 *   <li>각 테스트는 기본 @Transactional 롤백으로 격리</li>
 *   <li>JpaConfig import → JPAQueryFactory + @EnableJpaAuditing 제공</li>
 * </ul>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, OrderAdvanceRepositoryImpl.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
// 프로파일을 지정하지 않으면 기본값 dev로 떠 application-dev.yaml의 LIQUIBASE_DATABASE_URL 등을 못 찾아 컨텍스트가 안 뜬다.
@ActiveProfiles("test")
@DisplayName("OrderAdvanceRepositoryImpl — getOrderList 실제 쿼리 검증")
class OrderAdvanceRepositoryImplTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private OrderAdvanceRepositoryImpl orderAdvanceRepository;

    /* ── 공통 픽스처 (각 테스트 트랜잭션 내부에서 생성, 롤백으로 정리됨) ── */
    private Member member;
    private Member creatorMember;
    private TicketDate ticketDate;
    private TicketInfo ticketInfoNormal;
    private TicketInfo ticketInfoSecond;
    private Long performanceId;
    private Performance performance;

    private static final String PERFORMANCE_TITLE  = "테스트 공연";
    private static final String PERFORMANCE_VENUE   = "테스트 공연장";
    private static final String PERFORMANCE_POSTER  = "https://example.com/poster.jpg";

    @BeforeEach
    void setUpBaseFixture() {
        member = persistMember("order-test@test.com");
        creatorMember = persistMember("creator-test@test.com");

        performance    = persistPerformance();
        performanceId  = performance.getId();
        ticketDate     = persistTicketDate(performance, LocalDateTime.now().plusDays(7));
        ticketInfoNormal  = persistTicketInfo(performance, TicketType.NORMAL,  10_000L);
        ticketInfoSecond = persistTicketInfo(performance, TicketType.NORMAL, 20_000L);

        em.flush();
        em.clear();
    }

    // ════════════════════════════════════════════════════════════════════
    //  기본 단건 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("기본 조회")
    class BasicQuery {

        @Test
        @DisplayName("주문 1건 + TicketPurchaseLog 2종 → OrderListDto 1개, ticketInfoDtosList size 2, finalPaymentAmount 정확")
        void singleOrder_twoTicketTypes_returnsCorrectDto() {
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            order.recordPaidAmount(40_000L);
            persistPurchaseLog(order, ticketInfoNormal,  2L);  // 10_000 * 2
            persistPurchaseLog(order, ticketInfoSecond, 1L);  // 20_000 * 1
            em.flush();
            em.clear();

            ResponseOrderDto response = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS);

            assertThat(response.getOrderListDtoList()).hasSize(1);

            OrderListDto dto = response.getOrderListDtoList().get(0);
            assertThat(dto.getOrderId()).isEqualTo(order.getOrderId());
            assertThat(dto.getTicketOrderStatus()).isEqualTo(TicketOrderStatus.SUCCESS);
            assertThat(dto.getEnableDate()).isEqualToIgnoringNanos(ticketDate.getEnableDate());
            assertThat(dto.getTicketInfoDtosList()).hasSize(2);
            assertThat(dto.getFinalPaymentAmount()).isEqualTo(40_000L);
        }

        @Test
        @DisplayName("주문 응답에 공연 정보(id·title·posterUrl·venueName)가 포함된다")
        void orderResponse_includesPerformanceFields() {
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            em.clear();

            ResponseOrderDto response = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS);

            OrderListDto dto = response.getOrderListDtoList().get(0);
            assertThat(dto.getPerformanceId()).isEqualTo(performanceId);
            assertThat(dto.getPerformanceTitle()).isEqualTo(PERFORMANCE_TITLE);
            assertThat(dto.getPosterUrl()).isEqualTo(PERFORMANCE_POSTER);
            assertThat(dto.getVenueName()).isEqualTo(PERFORMANCE_VENUE);
        }

        @Test
        @DisplayName("구매 로그가 없는 SUCCESS 주문 → ticketInfoDtosList 비어있고 finalPaymentAmount = 0")
        void orderWithNoPurchaseLog_returnsDto_withNullTicketInfos() {
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            em.clear();

            ResponseOrderDto response = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS);

            assertThat(response.getOrderListDtoList()).hasSize(1);
            assertThat(response.getOrderListDtoList().get(0).getTicketInfoDtosList()).isNullOrEmpty();
            assertThat(response.getOrderListDtoList().get(0).getFinalPaymentAmount()).isEqualTo(0L);
        }

        @Test
        @DisplayName("다른 회원의 주문은 결과에 포함되지 않는다")
        void otherMemberOrders_areNotIncluded() {
            Member other = persistMember("other@test.com");
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistOrder(other,  ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            em.clear();

            ResponseOrderDto response = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS);

            assertThat(response.getOrderListDtoList()).hasSize(1);
        }

        @Test
        @DisplayName("SUCCESS 필터는 SUCCESS만 반환하고 PENDING·CANCEL은 제외한다")
        void successFilter_excludesPendingAndCancel() {
            persistOrder(member, ticketDate, TicketOrderStatus.PENDING);
            Order success = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistOrder(member, ticketDate, TicketOrderStatus.CANCEL);
            em.flush();
            em.clear();

            List<OrderListDto> result = orderAdvanceRepository
                    .getOrderList(member, 0L, OrderListFilter.SUCCESS)
                    .getOrderListDtoList();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getOrderId()).isEqualTo(success.getOrderId());
        }

        @Test
        @DisplayName("CANCEL 필터는 CANCEL만 반환하고 결제 실패(FAIL)·PENDING·SUCCESS는 제외한다")
        void cancelFilter_excludesFailPendingAndSuccess() {
            persistOrder(member, ticketDate, TicketOrderStatus.PENDING);
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            Order cancel = persistOrder(member, ticketDate, TicketOrderStatus.CANCEL);
            persistOrder(member, ticketDate, TicketOrderStatus.FAIL);
            em.flush();
            em.clear();

            List<OrderListDto> result = orderAdvanceRepository
                    .getOrderList(member, 0L, OrderListFilter.CANCEL)
                    .getOrderListDtoList();

            assertThat(result).extracting(OrderListDto::getOrderId)
                    .containsExactly(cancel.getOrderId());
        }

        @Test
        @DisplayName("PENDING 필터는 결제대기 주문이 있어도 항상 빈 목록을 반환한다")
        void pendingFilter_alwaysEmpty() {
            persistOrder(member, ticketDate, TicketOrderStatus.PENDING);
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistOrder(member, ticketDate, TicketOrderStatus.CANCEL);
            persistOrder(member, ticketDate, TicketOrderStatus.FAIL);
            em.flush();
            em.clear();

            ResponseOrderDto response = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.PENDING);

            assertThat(response.getOrderListDtoList()).isEmpty();
        }

        @Test
        @DisplayName("SUCCESS 필터는 공연 시작 전후 구분 없이 SUCCESS 주문을 전부 반환한다 " +
                "(원래 UPCOMING_SUCCESS/PAST_SUCCESS로 나뉘어 있었으나 구분 이유가 기록돼 있지 않아 통합함)")
        void successFilter_includesOrdersRegardlessOfPerformanceStart() {
            TicketDate pastTicketDate = persistTicketDate(performance, LocalDateTime.now().minusDays(1));
            Order past = persistOrder(member, pastTicketDate, TicketOrderStatus.SUCCESS);
            Order upcoming = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS); // 미래 회차
            em.flush();
            em.clear();

            List<OrderListDto> result = orderAdvanceRepository
                    .getOrderList(member, 0L, OrderListFilter.SUCCESS)
                    .getOrderListDtoList();

            assertThat(result).extracting(OrderListDto::getOrderId)
                    .containsExactlyInAnyOrder(past.getOrderId(), upcoming.getOrderId());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  예매자(buyer) 정보 — task.md "예매자 정보를 요청에 담을 자리가 없습니다"
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("예매자 정보 — buyer_name/email/phoneNumber는 결제한 member 본인과 구분되고, " +
            "값이 없는 과거 주문만 member 정보로 대체된다")
    class BuyerInfo {

        @Test
        @DisplayName("recordBuyerInfo로 기록된 예매자 정보가 있으면 그 값을 그대로 반환한다 (결제한 member와 다른 값)")
        void recordedBuyerInfo_returnedAsIs() {
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            LocalDate buyerBirth = LocalDate.of(2000, 5, 5);
            order.recordBuyerInfo("예매자", buyerBirth, "buyer@test.com", "010-1111-2222");
            em.flush();
            em.clear();

            OrderListDto dto = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS)
                    .getOrderListDtoList().get(0);

            assertThat(dto.getBuyerName()).isEqualTo("예매자");
            assertThat(dto.getBuyerBirthDate()).isEqualTo(buyerBirth);
            assertThat(dto.getBuyerEmail()).isEqualTo("buyer@test.com");
            assertThat(dto.getBuyerPhoneNumber()).isEqualTo("010-1111-2222");
        }

        @Test
        @DisplayName("buyer_name 컬럼이 생기기 전(과거) 주문 — recordBuyerInfo 호출 이력이 없으면 결제한 member 본인 " +
                "이름/이메일/전화번호로 대체되어 반환된다")
        void legacyOrderWithoutBuyerInfo_fallsBackToPayingMember() {
            Member payer = persistMember("payer-fallback@test.com");
            payer.updateVerificationInfo("010-9999-8888", "결제자본인", null, null, null, null, null);
            persistOrder(payer, ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            em.clear();

            OrderListDto dto = orderAdvanceRepository.getOrderList(payer, 0L, OrderListFilter.SUCCESS)
                    .getOrderListDtoList().get(0);

            assertThat(dto.getBuyerName()).isEqualTo("결제자본인");
            assertThat(dto.getBuyerEmail()).isEqualTo("payer-fallback@test.com");
            assertThat(dto.getBuyerPhoneNumber()).isEqualTo("010-9999-8888");
        }

        @Test
        @DisplayName("buyerBirthDate는 과거 주문에 대해 member 정보로 대체하지 않는다(discountAmount coalesce(0)과 " +
                "동일한 트레이드오프 — member는 생년월일을 year/month/day로 나눠 저장해 DB에서 바로 합칠 수 없다)")
        void legacyOrderWithoutBuyerInfo_buyerBirthDateStaysNull() {
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            em.clear();

            OrderListDto dto = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS)
                    .getOrderListDtoList().get(0);

            assertThat(dto.getBuyerBirthDate()).isNull();
        }

        @Test
        @DisplayName("getOrderByPaymentId 단건 조회도 동일하게 예매자 정보를 반환한다")
        void getOrderByPaymentId_returnsBuyerInfo() {
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            order.recordBuyerInfo("예매자", LocalDate.of(2000, 5, 5), "buyer@test.com", "010-1111-2222");
            em.flush();
            em.clear();

            OrderListDto dto = orderAdvanceRepository.getOrderByPaymentId(member, order.getPaymentKey()).orElseThrow();

            assertThat(dto.getBuyerName()).isEqualTo("예매자");
            assertThat(dto.getBuyerEmail()).isEqualTo("buyer@test.com");
            assertThat(dto.getBuyerPhoneNumber()).isEqualTo("010-1111-2222");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  커서 기반 페이징
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("커서 페이징")
    class CursorPaging {

        @Test
        @DisplayName("cursorId=0 → 전체 주문 반환 (orderId > 0 조건)")
        void cursorIdZero_returnsAllOrders() {
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            em.clear();

            assertThat(orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS).getOrderListDtoList()).hasSize(2);
        }

        @Test
        @DisplayName("cursorId가 중간 orderId면 그보다 큰 orderId만 반환된다")
        void cursorId_excludesEarlierOrders() {
            Order first  = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            Order second = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            Order third  = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            em.clear();

            List<OrderListDto> result = orderAdvanceRepository.getOrderList(member, first.getOrderId(), OrderListFilter.SUCCESS)
                    .getOrderListDtoList();

            assertThat(result).hasSize(2);
            assertThat(result).extracting(OrderListDto::getOrderId)
                    .containsExactly(second.getOrderId(), third.getOrderId());
        }

        @Test
        @DisplayName("결과는 orderId 오름차순 정렬이다")
        void results_areOrderedByOrderIdAsc() {
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            em.clear();

            List<Long> ids = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS)
                    .getOrderListDtoList()
                    .stream().map(OrderListDto::getOrderId).toList();

            assertThat(ids).isSorted();
        }

        @Test
        @DisplayName("cursorId가 마지막 orderId와 같으면 빈 리스트 반환")
        void cursorIdEqualToLastOrderId_returnsEmpty() {
            Order last = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            em.clear();

            ResponseOrderDto response = orderAdvanceRepository.getOrderList(member, last.getOrderId(), OrderListFilter.SUCCESS);

            assertThat(response.getOrderListDtoList()).isEmpty();
            assertThat(response.getHasNext()).isFalse();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  hasNext 플래그 (페이지네이션 신호)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("hasNext 플래그")
    class HasNextFlag {

        @Test
        @DisplayName("결과 11개 이상 → 목록 10개 반환, hasNext=true")
        void elevenResults_returnstenItems_hasNextTrue() {
            for (int i = 0; i < 11; i++) {
                persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            }
            em.flush();
            em.clear();

            ResponseOrderDto response = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS);

            assertThat(response.getOrderListDtoList()).hasSize(10);
            assertThat(response.getHasNext()).isTrue();
        }

        @Test
        @DisplayName("결과 10개 이하 → 전체 반환, hasNext=false")
        void tenOrFewerResults_hasNextFalse() {
            for (int i = 0; i < 5; i++) {
                persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            }
            em.flush();
            em.clear();

            ResponseOrderDto response = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS);

            assertThat(response.getOrderListDtoList()).hasSize(5);
            assertThat(response.getHasNext()).isFalse();
        }

        @Test
        @DisplayName("결과 정확히 10개 → 10개 반환, hasNext=false")
        void exactlyTenResults_hasNextFalse() {
            for (int i = 0; i < 10; i++) {
                persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            }
            em.flush();
            em.clear();

            ResponseOrderDto response = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS);

            assertThat(response.getOrderListDtoList()).hasSize(10);
            assertThat(response.getHasNext()).isFalse();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  TicketInfo 2차 쿼리 조립
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("TicketInfo 조립 (2차 쿼리)")
    class TicketInfoAssembly {

        @Test
        @DisplayName("여러 주문의 TicketInfo가 각 OrderListDto에 올바르게 조립된다")
        void multipleOrders_ticketInfosAssembledPerOrder() {
            Order orderA = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            Order orderB = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(orderA, ticketInfoNormal,  3L);
            persistPurchaseLog(orderB, ticketInfoSecond, 1L);
            em.flush();
            em.clear();

            List<OrderListDto> result = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS).getOrderListDtoList();

            OrderListDto dtoA = result.stream()
                    .filter(d -> d.getOrderId().equals(orderA.getOrderId()))
                    .findFirst().orElseThrow();
            OrderListDto dtoB = result.stream()
                    .filter(d -> d.getOrderId().equals(orderB.getOrderId()))
                    .findFirst().orElseThrow();

            assertThat(dtoA.getTicketInfoDtosList()).hasSize(1);
            assertThat(dtoA.getTicketInfoDtosList().get(0).getTicketType()).isEqualTo(TicketType.NORMAL);
            assertThat(dtoA.getTicketInfoDtosList().get(0).getCount()).isEqualTo(3L);

            assertThat(dtoB.getTicketInfoDtosList()).hasSize(1);
            assertThat(dtoB.getTicketInfoDtosList().get(0).getTicketType()).isEqualTo(TicketType.NORMAL);
            assertThat(dtoB.getTicketInfoDtosList().get(0).getCount()).isEqualTo(1L);
        }

        @Test
        @DisplayName("단일 주문에 동일 ticketType 로그 2개 → 각각 별도 TicketInfoDtos로 반환")
        void sameOrderTwoPurchaseLogs_returnsTwoTicketInfoEntries() {
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(order, ticketInfoNormal, 2L);
            persistPurchaseLog(order, ticketInfoNormal, 3L);
            em.flush();
            em.clear();

            List<OrderListDto> result = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS).getOrderListDtoList();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getTicketInfoDtosList()).hasSize(2);

            List<Long> counts = result.get(0).getTicketInfoDtosList().stream()
                    .map(TicketInfoDtos::getCount).toList();
            assertThat(counts).containsExactlyInAnyOrder(2L, 3L);
        }

        @Test
        @DisplayName("price·ticketType이 DTO에 정확히 매핑된다")
        void ticketInfoFields_correctlyMappedToDto() {
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(order, ticketInfoNormal,  5L);
            persistPurchaseLog(order, ticketInfoSecond, 2L);
            em.flush();
            em.clear();

            OrderListDto dto = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS).getOrderListDtoList().get(0);

            assertThat(dto.getTicketInfoDtosList())
                    .extracting(TicketInfoDtos::getTicketType)
                    .containsExactly(TicketType.NORMAL, TicketType.NORMAL);

            TicketInfoDtos firstLineInfo = dto.getTicketInfoDtosList().stream()
                    .filter(t -> t.getPrice().equals(10_000L))
                    .findFirst().orElseThrow();
            assertThat(firstLineInfo.getPrice()).isEqualTo(10_000L);
            assertThat(firstLineInfo.getCount()).isEqualTo(5L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  finalPaymentAmount — 할인 적용 최종 결제 금액
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("finalPaymentAmount — 할인 적용 최종 결제 금액")
    class FinalPaymentAmount {

        @Test
        @DisplayName("finalPaymentAmount는 주문에 저장된 실제 결제액(paidAmount)을 그대로 내려준다")
        void noDiscount_finalPaymentEqualsPaidAmount() {
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            order.recordPaidAmount(40_000L);
            persistPurchaseLog(order, ticketInfoNormal,  2L);  // 10_000 * 2
            persistPurchaseLog(order, ticketInfoSecond, 1L);  // 20_000 * 1
            em.flush();
            em.clear();

            OrderListDto dto = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS).getOrderListDtoList().get(0);

            assertThat(dto.getFinalPaymentAmount()).isEqualTo(40_000L);
        }

        @Test
        @DisplayName("FIXED 할인 + 여러 장 — 할인을 다시 계산하지 않아 실제 결제액(할인액 × 매수 반영)과 일치한다")
        void fixedDiscount_multipleTickets_matchesActualPayment() {
            Discount discount = persistDiscount(performance, DiscountType.FIXED, "5000");
            Order order = persistOrderWithDiscount(member, ticketDate, TicketOrderStatus.SUCCESS, discount);
            order.recordPaidAmount(10_000L); // 주문 생성 시 계산: 20_000 - 5_000 * 2
            persistPurchaseLog(order, ticketInfoNormal, 2L);
            em.flush();
            em.clear();

            OrderListDto dto = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS).getOrderListDtoList().get(0);

            assertThat(dto.getFinalPaymentAmount()).isEqualTo(10_000L);
        }

        @Test
        @DisplayName("취소 주문 — 일부만 환불돼도 finalPaymentAmount는 원래 결제했던 금액(paidAmount + cancelAmount)")
        void cancelledOrder_finalPaymentIsOriginalPaid() {
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            order.recordPaidAmount(30_000L);
            order.cancelOrder(LocalDateTime.now(), 21_000L);
            persistPurchaseLog(order, ticketInfoNormal, 3L);
            em.flush();
            em.clear();

            OrderListDto dto = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.CANCEL).getOrderListDtoList().get(0);

            assertThat(dto.getFinalPaymentAmount()).isEqualTo(30_000L);
            assertThat(dto.getRefundAmount()).as("최종 환불 금액은 실제 환불된 금액").isEqualTo(21_000L);
        }

        @Test
        @DisplayName("단건 상세 조회 — 취소 주문은 결제 금액·할인 금액과 함께 실제 환불 금액을, 결제완료 주문은 환불 0을 내려준다")
        void orderDetail_refundAmount() {
            Order cancelled = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            cancelled.recordPaidAmount(30_000L);
            cancelled.recordDiscountAmount(3_000L);
            cancelled.cancelOrder(LocalDateTime.now(), 21_000L);
            Order paid = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            paid.recordPaidAmount(10_000L);
            em.flush();
            em.clear();

            OrderListDto cancelledDto = orderAdvanceRepository.getOrderByPaymentId(member, cancelled.getPaymentKey()).orElseThrow();
            OrderListDto paidDto = orderAdvanceRepository.getOrderByPaymentId(member, paid.getPaymentKey()).orElseThrow();

            assertThat(cancelledDto.getFinalPaymentAmount()).isEqualTo(30_000L);
            assertThat(cancelledDto.getDiscountAmount()).isEqualTo(3_000L);
            assertThat(cancelledDto.getRefundAmount()).isEqualTo(21_000L);
            assertThat(paidDto.getRefundAmount()).isZero();
        }

        @Test
        @DisplayName("단건 상세 조회 — 결제대기 취소로 FAIL이 된 주문은 결제 예정 금액이 전액 환불로 조회된다")
        void failOrders_byCause() {
            Order pendingCancelled = persistOrder(member, ticketDate, TicketOrderStatus.PENDING);
            pendingCancelled.recordPaidAmount(20_000L);
            pendingCancelled.failPaymentWithFullRefund();
            em.flush();
            em.clear();

            OrderListDto pendingCancelledDto = orderAdvanceRepository
                    .getOrderByPaymentId(member, pendingCancelled.getPaymentKey()).orElseThrow();

            assertThat(pendingCancelledDto.getFinalPaymentAmount()).isEqualTo(20_000L);
            assertThat(pendingCancelledDto.getRefundAmount()).isEqualTo(20_000L);
        }

        @Test
        @DisplayName("할인 금액을 기록해 둔 주문 → discountAmount가 그대로 조회되고, 미기록 주문은 0으로 내려간다")
        void discountAmount_recordedOrExplicitlyZero() {
            Discount discount = persistDiscount(performance, DiscountType.PERCENT, "20");
            Order discounted = persistOrderWithDiscount(member, ticketDate, TicketOrderStatus.SUCCESS, discount);
            persistPurchaseLog(discounted, ticketInfoNormal, 1L).recordDiscount(discount, 2_000L);  // 10_000
            discounted.recordDiscountAmount(2_000L);

            Order plain = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(plain, ticketInfoNormal, 1L);
            em.flush();
            em.clear();

            List<OrderListDto> result = orderAdvanceRepository
                    .getOrderList(member, 0L, OrderListFilter.SUCCESS)
                    .getOrderListDtoList();

            OrderListDto discountedDto = result.stream()
                    .filter(d -> d.getOrderId().equals(discounted.getOrderId())).findFirst().orElseThrow();
            OrderListDto plainDto = result.stream()
                    .filter(d -> d.getOrderId().equals(plain.getOrderId())).findFirst().orElseThrow();

            assertThat(discountedDto.getDiscountAmount()).isEqualTo(2_000L);
            assertThat(plainDto.getDiscountAmount()).isEqualTo(0L);
            assertThat(discountedDto.getDiscountName()).isEqualTo("테스트 할인");
            assertThat(plainDto.getDiscountName()).isNull();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  티켓마다 다른 할인이 섞인 주문(v3 구매) 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("할인이 섞인 주문 — 주문 단위 할인 종류·값은 null이어도 할인 금액은 0보다 크다")
    class MixedDiscountOrder {

        private Order mixed;

        @BeforeEach
        void persistMixedOrder() {
            Discount percent = persistDiscount(performance, DiscountType.PERCENT, "10");
            Discount fixed = persistDiscount(performance, DiscountType.FIXED, "3000");
            mixed = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            mixed.applyDiscountSnapshots(List.of(percent, fixed));
            mixed.recordPaidAmount(33_000L);     // 정가 40,000 - (1,000 + 6,000)
            mixed.recordDiscountAmount(7_000L);
            persistPurchaseLog(mixed, ticketInfoNormal, 1L).recordDiscount(percent, 1_000L);
            persistPurchaseLog(mixed, ticketInfoNormal, 2L).recordDiscount(fixed, 6_000L);
            persistPurchaseLog(mixed, ticketInfoNormal, 1L).recordDiscount(null, 0L);
            em.flush();
            em.clear();
        }

        private void assertMixed(OrderListDto dto) {
            assertThat(dto.getDiscountType()).isNull();
            assertThat(dto.getDiscountValue()).isNull();
            assertThat(dto.getDiscountName()).isEqualTo("테스트 할인, 테스트 할인");
            assertThat(dto.getDiscountAmount()).isEqualTo(7_000L);
            assertThat(dto.getFinalPaymentAmount()).isEqualTo(33_000L);
            assertThat(dto.getTicketInfoDtosList())
                    .extracting(TicketInfoDtos::getCount, TicketInfoDtos::getDiscountType, TicketInfoDtos::getDiscountValue,
                            TicketInfoDtos::getDiscountName, TicketInfoDtos::getDiscountAmount)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple(1L, DiscountType.PERCENT, "10", "테스트 할인", 1_000L),
                            org.assertj.core.groups.Tuple.tuple(2L, DiscountType.FIXED, "3000", "테스트 할인", 6_000L),
                            org.assertj.core.groups.Tuple.tuple(1L, null, null, null, 0L));
        }

        @Test
        @DisplayName("주문 목록 — 줄별 할인이 티켓 항목마다 내려간다")
        void orderList() {
            List<OrderListDto> orders = orderAdvanceRepository
                    .getOrderList(member, 0L, OrderListFilter.SUCCESS).getOrderListDtoList();

            assertThat(orders).singleElement().satisfies(this::assertMixed);
        }

        @Test
        @DisplayName("주문 단건 — 목록과 같은 값이 내려간다")
        void orderDetail() {
            assertMixed(orderAdvanceRepository.getOrderByPaymentId(member, mixed.getPaymentKey()).orElseThrow());
        }

        @Test
        @DisplayName("주문 단위 할인명 — 목록·단건 모두 구매 로그 id 순으로 잇고, 같은 할인을 쓴 행은 한 번만 넣는다")
        void discountName_joinedInLogIdOrderWithoutDuplicates() {
            Discount early = persistDiscount(performance, DiscountType.FIXED, "3000");
            early.update("조기 예매", DiscountType.FIXED, "3000");
            Discount student = persistDiscount(performance, DiscountType.PERCENT, "10");
            student.update("학생", DiscountType.PERCENT, "10");
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            TicketPurChaseLog first = persistPurchaseLog(order, ticketInfoNormal, 1L);
            first.recordDiscount(early, 3_000L);
            persistPurchaseLog(order, ticketInfoNormal, 1L).recordDiscount(student, 1_000L);
            persistPurchaseLog(order, ticketInfoNormal, 1L).recordDiscount(early, 3_000L);
            Object firstLogId = em.getId(first);
            em.flush();
            em.clear();
            // 첫 행을 다시 써서 물리적 저장 순서를 맨 뒤로 보낸다 — 정렬이 없으면 "학생"이 먼저 나온다.
            em.getEntityManager().createNativeQuery("UPDATE ticket_pur_chase_log SET count = count WHERE id = ?1")
                    .setParameter(1, firstLogId).executeUpdate();

            OrderListDto listed = orderAdvanceRepository.getOrderList(member, 0L, OrderListFilter.SUCCESS)
                    .getOrderListDtoList().stream()
                    .filter(d -> d.getOrderId().equals(order.getOrderId())).findFirst().orElseThrow();
            OrderListDto detail = orderAdvanceRepository.getOrderByPaymentId(member, order.getPaymentKey()).orElseThrow();

            assertThat(listed.getDiscountName()).isEqualTo("조기 예매, 학생");
            assertThat(detail.getDiscountName()).isEqualTo("조기 예매, 학생");
        }

        @Test
        @DisplayName("창작자 예매 목록 — 구매 로그가 여러 행이어도 주문당 한 행이고 할인 금액은 그대로다")
        void creatorReservationRows() {
            assertThat(orderAdvanceRepository.getReservationRows(performanceId, ticketDate.getId(), 0L, null).reservations)
                    .singleElement()
                    .satisfies(row -> {
                        assertThat(row.getOrderId()).isEqualTo(mixed.getOrderId());
                        assertThat(row.getTicketCount()).isEqualTo(4L);
                        assertThat(row.getDiscountType()).isNull();
                        assertThat(row.getDiscountValue()).isNull();
                        assertThat(row.getDiscountAmount()).isEqualTo(7_000L);
                    });
        }

        @Test
        @DisplayName("줄별 할인 기록이 없는 과거 주문 — 티켓 항목의 할인 금액은 0이 아니라 null이다")
        void legacyLog_discountAmountIsNull() {
            Order legacy = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(legacy, ticketInfoNormal, 1L);
            em.flush();
            em.clear();

            OrderListDto dto = orderAdvanceRepository.getOrderByPaymentId(member, legacy.getPaymentKey()).orElseThrow();

            assertThat(dto.getTicketInfoDtosList()).singleElement()
                    .satisfies(info -> assertThat(info.getDiscountAmount()).isNull());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getOrderAggsForSummary — creator 정산 요약 경량 쿼리
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getOrderAggsForSummary — creator 정산 요약")
    class GetOrderAggsForSummary {

        private ReservationSessionSummaryDto onlySession(ReservationSummaryDto summary) {
            assertThat(summary.getSession()).isNotNull();
            return summary.getSession();
        }

        @Test
        @DisplayName("SUCCESS 주문만 있을 때 → totalPaymentAmount = paidAmount 합계, refund·fee = 0")
        void allSuccess_onlyPaymentSet() {
            Member r1 = persistReserver("sum1@test.com", "010-0001-0001");
            Member r2 = persistReserver("sum2@test.com", "010-0002-0002");
            Order o1 = persistOrder(r1, ticketDate, TicketOrderStatus.SUCCESS);
            Order o2 = persistOrder(r2, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(o1, ticketInfoNormal,  1L);  // 10_000
            persistPurchaseLog(o2, ticketInfoSecond, 1L);  // 20_000
            o1.recordPaidAmount(10_000L);
            o2.recordPaidAmount(20_000L);
            em.flush();
            em.clear();

            List<ReservationOrderAggDto> aggs =
                    orderAdvanceRepository.getOrderAggsForSummary(performanceId, ticketDate.getId());
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연명", aggs));

            assertThat(session.getTotalPaymentAmount()).isEqualTo(30_000L);
            assertThat(session.getTotalRefundAmount()).isEqualTo(0L);
            // 수수료 = 결제액 × settlement.fee-rate(기본 6.5%, 원 미만 절사)
            assertThat(session.getTotalPlatformFee()).isEqualTo(1_950L);
            assertThat(session.getFinalSettlementAmount()).isEqualTo(28_050L);
        }

        @Test
        @DisplayName("CANCEL 주문(전액환불) → totalRefundAmount = canceledAmount 합계, paidAmount는 0이라 finalSettlement에 영향 없음")
        void cancelOrders_refundedFromSettlement() {
            Member r1 = persistReserver("sum3@test.com", "010-0003-0003");
            Member r2 = persistReserver("sum4@test.com", "010-0004-0004");
            Order success = persistOrder(r1, ticketDate, TicketOrderStatus.SUCCESS);
            Order cancel  = persistOrder(r2, ticketDate, TicketOrderStatus.CANCEL);
            persistPurchaseLog(success, ticketInfoNormal, 2L);  // 20_000
            persistPurchaseLog(cancel,  ticketInfoNormal, 1L);  // 10_000 → refund
            success.recordPaidAmount(20_000L);
            cancel.recordPaidAmount(10_000L);
            // 취소 확정 후 상태(§0 취소·환불 모델): paidAmount는 환불된 만큼 차감되어 0, cancelAmount가 환불액을 보유
            cancel.cancelOrder(LocalDateTime.now(), 10_000L);
            em.flush();
            em.clear();

            List<ReservationOrderAggDto> aggs =
                    orderAdvanceRepository.getOrderAggsForSummary(performanceId, ticketDate.getId());
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연명", aggs));

            assertThat(session.getTotalPaymentAmount()).isEqualTo(20_000L);
            assertThat(session.getTotalRefundAmount()).isEqualTo(10_000L);
            // 전액환불된 CANCEL 주문의 paidAmount는 0이라 totalPaymentAmount(20_000, SUCCESS분)에
            // 아무 영향이 없다 — totalRefund는 표시용일 뿐 정산액에서 다시 빼지 않는다.
            assertThat(session.getFinalSettlementAmount()).isEqualTo(18_700L);  // 20_000 - 수수료 1_300(6.5%)
        }

        @Test
        @DisplayName("PERCENT 할인 적용 SUCCESS → order.paidAmount(할인 후 확정 금액)가 totalPaymentAmount에 그대로 반영된다")
        void discountedSuccess_reflectedInSummary() {
            Member r = persistReserver("sum5@test.com", "010-0005-0005");
            Discount discount = persistDiscount(performance, DiscountType.PERCENT, "10");
            Order order = persistOrderWithDiscount(r, ticketDate, TicketOrderStatus.SUCCESS, discount);
            persistPurchaseLog(order, ticketInfoNormal, 1L);  // 10_000 * 90% = 9_000
            order.recordPaidAmount(9_000L);
            em.flush();
            em.clear();

            List<ReservationOrderAggDto> aggs =
                    orderAdvanceRepository.getOrderAggsForSummary(performanceId, ticketDate.getId());
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연명", aggs));

            assertThat(session.getTotalPaymentAmount()).isEqualTo(9_000L);
        }

        @Test
        @DisplayName("FIXED 할인 + 티켓 2매 → totalCount가 반영된 실제 결제 금액(paidAmount)이 그대로 집계된다")
        void fixedDiscountWithMultipleTickets_usesActualPaidAmount() {
            // TicketDiscountPolicy: FIXED는 그 할인을 고른 줄의 매수만큼 장당 차감한다.
            // 원가 20_000(10_000 * 2매)에서 FIXED 3000 할인 → 20_000 - 3000*2 = 14_000이 실제 결제 금액.
            // (예전에는 통계 쿼리가 unitPrice*count 합계에 discountValue를 수량 곱셈 없이 재적용해
            //  17_000으로 잘못 집계되는 문제가 있었다.)
            Member r = persistReserver("sum7@test.com", "010-0007-0007");
            Discount discount = persistDiscount(performance, DiscountType.FIXED, "3000");
            Order order = persistOrderWithDiscount(r, ticketDate, TicketOrderStatus.SUCCESS, discount);
            persistPurchaseLog(order, ticketInfoNormal, 2L);  // 10_000 * 2 = 20_000 (원가)
            order.recordPaidAmount(14_000L);
            em.flush();
            em.clear();

            List<ReservationOrderAggDto> aggs =
                    orderAdvanceRepository.getOrderAggsForSummary(performanceId, ticketDate.getId());
            ReservationSessionSummaryDto session = onlySession(ReservationSummaryDto.from("공연명", aggs));

            assertThat(session.getTotalPaymentAmount()).isEqualTo(14_000L);
        }

        @Test
        @DisplayName("PENDING 주문은 summary에 포함되지 않는다")
        void pendingOrder_excludedFromSummary() {
            Member r = persistReserver("sum6@test.com", "010-0006-0006");
            Order order = persistOrder(r, ticketDate, TicketOrderStatus.PENDING);
            persistPurchaseLog(order, ticketInfoNormal, 1L);
            em.flush();
            em.clear();

            List<ReservationOrderAggDto> aggs =
                    orderAdvanceRepository.getOrderAggsForSummary(performanceId, ticketDate.getId());

            assertThat(aggs).isEmpty();
        }

        @Test
        @DisplayName("할인 금액을 기록해 둔 주문 여러 건 → totalDiscountAmount가 회차 단위로 합산된다")
        void discountAmount_summedAcrossOrders() {
            Member r1 = persistReserver("sum8@test.com", "010-0008-0008");
            Member r2 = persistReserver("sum9@test.com", "010-0009-0009");
            Discount discount = persistDiscount(performance, DiscountType.PERCENT, "10");
            Order o1 = persistOrderWithDiscount(r1, ticketDate, TicketOrderStatus.SUCCESS, discount);
            Order o2 = persistOrderWithDiscount(r2, ticketDate, TicketOrderStatus.SUCCESS, discount);
            persistPurchaseLog(o1, ticketInfoNormal, 1L);  // 10_000 * 90% = 9_000
            persistPurchaseLog(o2, ticketInfoNormal, 1L);
            o1.recordPaidAmount(9_000L);
            o1.recordDiscountAmount(1_000L);
            o2.recordPaidAmount(9_000L);
            o2.recordDiscountAmount(1_000L);
            em.flush();
            em.clear();

            List<ReservationOrderAggDto> aggs =
                    orderAdvanceRepository.getOrderAggsForSummary(performanceId, ticketDate.getId());

            assertThat(aggs).hasSize(1);
            assertThat(aggs.get(0).getDiscountAmount()).isEqualTo(2_000L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getSettlementCandidatesFor... — 정산 자동 배치 후보 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getSettlementCandidatesForSeason — 시즌 정산 후보")
    class GetSettlementCandidatesForSeason {

        @Test
        @DisplayName("시즌 회차 주문 → performance/enableDate 기준으로 성공·취소 금액이 집계된다")
        void endedSeason_returnsAggregatedCandidate() {
            LocalDateTime now = LocalDateTime.now();
            Performance ended = persistPerformance(false, now.minusDays(1));
            TicketDate endedTicketDate = persistTicketDate(ended, now.minusDays(3));
            Order success = persistOrder(member, ended, endedTicketDate, TicketOrderStatus.SUCCESS);
            Order cancel = persistOrder(member, ended, endedTicketDate, TicketOrderStatus.CANCEL);
            success.recordPaidAmount(20_000L);
            cancel.recordPaidAmount(10_000L);
            cancel.cancelOrder(LocalDateTime.now(), 10_000L);
            em.flush();
            em.clear();

            List<SettlementOrderAggDto> result =
                    orderAdvanceRepository.getSettlementCandidatesForTicketDates(List.of(endedTicketDate.getId()));

            assertThat(result).hasSize(1);
            SettlementOrderAggDto candidate = result.get(0);
            assertThat(candidate.getPerformanceId()).isEqualTo(ended.getId());
            assertThat(candidate.getEnableDate()).isEqualToIgnoringNanos(endedTicketDate.getEnableDate());
            assertThat(candidate.getPaidAmount()).isEqualTo(20_000L);
            assertThat(candidate.getCancelAmount()).isEqualTo(10_000L);
        }

        @Test
        @DisplayName("오픈런 시즌도 일반 공연과 똑같이 집계된다")
        void endedOpenRunSeason_returnsCandidate() {
            LocalDateTime now = LocalDateTime.now();
            Performance openRun = persistPerformance(true, now.minusDays(1));
            TicketDate td = persistTicketDate(openRun, now.minusDays(2));
            persistOrder(member, openRun, td, TicketOrderStatus.SUCCESS).recordPaidAmount(15_000L);
            em.flush();
            em.clear();

            List<SettlementOrderAggDto> result =
                    orderAdvanceRepository.getSettlementCandidatesForTicketDates(List.of(td.getId()));

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getPaidAmount()).isEqualTo(15_000L);
        }

        @Test
        @DisplayName("PENDING 주문만 있는 회차는 후보에서 제외된다")
        void pendingOnly_excluded() {
            LocalDateTime now = LocalDateTime.now();
            Performance ended = persistPerformance(false, now.minusDays(1));
            TicketDate td = persistTicketDate(ended, now.minusDays(3));
            persistOrder(member, ended, td, TicketOrderStatus.PENDING);
            em.flush();
            em.clear();

            List<SettlementOrderAggDto> result =
                    orderAdvanceRepository.getSettlementCandidatesForTicketDates(List.of(td.getId()));

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("같은 공연에 같은 일시 회차가 두 개면 회차 id마다 한 행씩 따로 집계된다")
        void sameDateTwoRounds_returnsOneRowPerTicketDate() {
            LocalDateTime now = LocalDateTime.now();
            Performance ended = persistPerformance(false, now.minusDays(1));
            LocalDateTime roundAt = now.minusDays(3);
            TicketDate first = persistTicketDate(ended, roundAt);
            TicketDate second = persistTicketDate(ended, roundAt);
            persistOrder(member, ended, first, TicketOrderStatus.SUCCESS).recordPaidAmount(10_000L);
            persistOrder(member, ended, second, TicketOrderStatus.SUCCESS).recordPaidAmount(30_000L);
            persistOrder(member, ended, second, TicketOrderStatus.SUCCESS).recordPaidAmount(5_000L);
            em.flush();
            em.clear();

            List<SettlementOrderAggDto> result = orderAdvanceRepository.getSettlementCandidatesForTicketDates(
                    List.of(first.getId(), second.getId()));

            assertThat(result)
                    .extracting(SettlementOrderAggDto::getPerformanceId, SettlementOrderAggDto::getTicketDateId,
                            SettlementOrderAggDto::getPaidAmount)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple(ended.getId(), first.getId(), 10_000L),
                            org.assertj.core.groups.Tuple.tuple(ended.getId(), second.getId(), 35_000L));
        }

        @Test
        @DisplayName("구매 뒤 회차 일시가 바뀌어 주문 스냅샷 일시가 서로 달라도 한 회차는 한 행이고, 일시는 회차의 현재 값이다")
        void roundDateChangedAfterPurchase_aggregatesAsOneRowWithCurrentRoundDate() {
            LocalDateTime now = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
            Performance ended = persistPerformance(false, now.minusDays(1));
            LocalDateTime originalAt = now.minusDays(5);
            LocalDateTime changedAt = now.minusDays(3);
            TicketDate td = persistTicketDate(ended, originalAt);
            Order before = persistOrder(member, ended, td, TicketOrderStatus.SUCCESS);
            before.recordPaidAmount(10_000L);
            Order after = persistOrder(member, ended, td, TicketOrderStatus.SUCCESS);
            after.recordPaidAmount(20_000L);
            em.flush();
            // 회차 일시 변경: 앞 주문은 옛 일시 스냅샷, 뒤 주문은 새 일시 스냅샷을 갖는다.
            em.getEntityManager().createNativeQuery("UPDATE ticket_date SET enable_date = ?1 WHERE id = ?2")
                    .setParameter(1, changedAt).setParameter(2, td.getId()).executeUpdate();
            em.getEntityManager().createNativeQuery("UPDATE orders SET enable_date = ?1 WHERE order_id = ?2")
                    .setParameter(1, originalAt).setParameter(2, before.getOrderId()).executeUpdate();
            em.getEntityManager().createNativeQuery("UPDATE orders SET enable_date = ?1 WHERE order_id = ?2")
                    .setParameter(1, changedAt).setParameter(2, after.getOrderId()).executeUpdate();
            em.clear();

            List<SettlementOrderAggDto> result =
                    orderAdvanceRepository.getSettlementCandidatesForTicketDates(List.of(td.getId()));

            assertThat(result).hasSize(1);
            SettlementOrderAggDto candidate = result.get(0);
            assertThat(candidate.getTicketDateId()).isEqualTo(td.getId());
            assertThat(candidate.getEnableDate()).isEqualTo(changedAt);
            assertThat(candidate.getPaidAmount()).isEqualTo(30_000L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getReservationsByTicketDate — 가격·할인 정보 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getReservationsByTicketDate — 회차 단위 예매 조회")
    class GetReservationsByTicketDate {

        @Test
        @DisplayName("할인 없는 주문 → paymentId·totalTicketCount·paymentAmount 정확")
        void noDiscount_pricesAreEqual() {
            Member reserver = persistReserver("buyer@test.com", "010-1234-5678");
            Order order = persistOrder(reserver, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(order, ticketInfoNormal, 2L);   // 10_000 * 2 = 20_000
            persistPurchaseLog(order, ticketInfoSecond, 1L);  // 20_000 * 1 = 20_000
            order.recordPaidAmount(40_000L);
            em.flush();
            em.clear();

            List<CreatorReservationDto> result = orderAdvanceRepository.getReservationsByTicketDate(
                    performanceId, ticketDate.getId());

            assertThat(result).hasSize(1);
            CreatorReservationDto dto = result.get(0);
            assertThat(dto.getPaymentId()).isEqualTo(order.getPaymentKey());
            assertThat(dto.getTotalTicketCount()).isEqualTo(3L);
            assertThat(dto.getPaymentAmount()).isEqualTo(40_000L);
            assertThat(dto.getRefundAmount()).isEqualTo(0L);
            assertThat(dto.getOrderCreatedDate()).isNotNull();
            // discount_amount 컬럼이 생기기 전에 만들어진 주문(record 호출 없음)과 동일하게 취급 — null → 0으로 coalesce
            assertThat(dto.getDiscountAmount()).isEqualTo(0L);
        }

        @Test
        @DisplayName("할인 금액을 기록해 둔 주문 → discountAmount가 그대로 조회된다")
        void discountAmountRecorded_returnedAsIs() {
            Member reserver = persistReserver("buyer.discount@test.com", "010-2222-3333");
            Discount discount = persistDiscount(performance, DiscountType.PERCENT, "20");
            Order order = persistOrderWithDiscount(reserver, ticketDate, TicketOrderStatus.SUCCESS, discount);
            persistPurchaseLog(order, ticketInfoNormal, 1L);  // 10_000
            order.recordPaidAmount(8_000L);       // 10_000 * 80 / 100
            order.recordDiscountAmount(2_000L);   // 10_000 - 8_000
            em.flush();
            em.clear();

            List<CreatorReservationDto> result = orderAdvanceRepository.getReservationsByTicketDate(
                    performanceId, ticketDate.getId());

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getDiscountAmount()).isEqualTo(2_000L);
        }

        @Test
        @DisplayName("같은 회원의 주문 2건 → paymentId별로 각각 1행씩 반환된다")
        void sameReserver_twoOrders_returnsTwoRows() {
            Member reserver = persistReserver("buyer.two@test.com", "010-1111-2222");
            Order orderA = persistOrder(reserver, ticketDate, TicketOrderStatus.SUCCESS);
            Order orderB = persistOrder(reserver, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(orderA, ticketInfoNormal, 1L);   // 10_000
            persistPurchaseLog(orderB, ticketInfoSecond, 2L);  // 40_000
            orderA.recordPaidAmount(10_000L);
            orderB.recordPaidAmount(40_000L);
            em.flush();
            em.clear();

            List<CreatorReservationDto> result = orderAdvanceRepository.getReservationsByTicketDate(
                    performanceId, ticketDate.getId());

            assertThat(result).hasSize(2);
            assertThat(result).extracting(CreatorReservationDto::getPaymentId)
                    .containsExactlyInAnyOrder(orderA.getPaymentKey(), orderB.getPaymentKey());

            CreatorReservationDto dtoA = result.stream()
                    .filter(d -> d.getPaymentId().equals(orderA.getPaymentKey())).findFirst().orElseThrow();
            assertThat(dtoA.getPaymentAmount()).isEqualTo(10_000L);

            CreatorReservationDto dtoB = result.stream()
                    .filter(d -> d.getPaymentId().equals(orderB.getPaymentKey())).findFirst().orElseThrow();
            assertThat(dtoB.getPaymentAmount()).isEqualTo(40_000L);
        }

        @Test
        @DisplayName("할인 적용 주문 → paymentAmount에 할인 후 확정 금액(order.paidAmount)이 그대로 반영된다")
        void discountedOrder_paymentAmountReflectsPaidAmount() {
            Member reserver = persistReserver("buyer2@test.com", "010-9999-1111");
            Discount discount = persistDiscount(performance, DiscountType.PERCENT, "20");
            Order order = persistOrderWithDiscount(reserver, ticketDate, TicketOrderStatus.SUCCESS, discount);
            persistPurchaseLog(order, ticketInfoNormal, 1L);  // 10_000
            order.recordPaidAmount(8_000L);  // 10_000 * 80 / 100
            em.flush();
            em.clear();

            List<CreatorReservationDto> result = orderAdvanceRepository.getReservationsByTicketDate(
                    performanceId, ticketDate.getId());

            assertThat(result).hasSize(1);
            CreatorReservationDto dto = result.get(0);
            assertThat(dto.getPaymentId()).isEqualTo(order.getPaymentKey());
            assertThat(dto.getPaymentAmount()).isEqualTo(8_000L);
            assertThat(dto.getOrderCreatedDate()).isNotNull();
        }

        @Test
        @DisplayName("CANCEL 주문(전액환불) → 환불금액=cancelAmount, 결제금액은 원금으로 복원, 최종정산금액=0")
        void cancelledOrder_isIncluded_withCancelFields() {
            Member reserver = persistReserver("buyer4@test.com", "010-0000-3333");
            Order order = persistOrder(reserver, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(order, ticketInfoNormal, 1L);  // 10_000
            order.recordPaidAmount(10_000L);
            order.cancelOrder(LocalDateTime.now(), 10_000L); // 전액환불 → paidAmount=0, cancelAmount=10_000
            em.flush();
            em.clear();

            List<CreatorReservationDto> result = orderAdvanceRepository.getReservationsByTicketDate(
                    performanceId, ticketDate.getId());

            assertThat(result).hasSize(1);
            CreatorReservationDto dto = result.get(0);
            assertThat(dto.getPaymentId()).isEqualTo(order.getPaymentKey());
            assertThat(dto.getTicketOrderStatus()).isEqualTo(TicketOrderStatus.CANCEL);
            assertThat(dto.getPaymentAmount()).isEqualTo(10_000L);   // paidAmount(0) + cancelAmount(10_000) 복원
            assertThat(dto.getRefundAmount()).isEqualTo(10_000L);
            assertThat(dto.getCancelFee()).isEqualTo(0L);
            assertThat(dto.getPlatformFee()).isEqualTo(0L);
            assertThat(dto.getFinalSettlementAmount()).isEqualTo(0L);
        }

        @Test
        @DisplayName("PENDING 주문은 결과에 포함되지 않는다")
        void pendingOrder_isExcluded() {
            Member reserver = persistReserver("buyer5@test.com", "010-7777-8888");
            Order order = persistOrder(reserver, ticketDate, TicketOrderStatus.PENDING);
            persistPurchaseLog(order, ticketInfoNormal, 1L);
            em.flush();
            em.clear();

            List<CreatorReservationDto> result = orderAdvanceRepository.getReservationsByTicketDate(
                    performanceId, ticketDate.getId());

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("SUCCESS → CANCEL 전환: 동일 paymentId로 항상 1건만 조회되고, 최종 결제금액·최종 취소금액이 각 상태에 맞게 반환된다")
        void successThenCancel_alwaysOneRow_correctAmounts() {
            Member reserver = persistReserver("transition@test.com", "010-1111-9999");
            Order order = persistOrder(reserver, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(order, ticketInfoNormal,  2L);   // 10_000 * 2 = 20_000
            persistPurchaseLog(order, ticketInfoSecond, 1L);   // 20_000 * 1 = 20_000
            order.recordPaidAmount(40_000L);
            em.flush();
            em.clear();

            List<CreatorReservationDto> successResult = orderAdvanceRepository.getReservationsByTicketDate(
                    performanceId, ticketDate.getId());

            assertThat(successResult).hasSize(1);
            CreatorReservationDto successDto = successResult.get(0);
            assertThat(successDto.getPaymentId()).isEqualTo(order.getPaymentKey());
            assertThat(successDto.getTicketOrderStatus()).isEqualTo(TicketOrderStatus.SUCCESS);
            assertThat(successDto.getPaymentAmount()).isEqualTo(40_000L);
            assertThat(successDto.getRefundAmount()).isEqualTo(0L);
            assertThat(successDto.getFinalSettlementAmount()).isEqualTo(37_400L);  // 40_000 - 수수료 2_600(6.5%)

            Order managedOrder = em.find(Order.class, order.getOrderId());
            managedOrder.cancelOrder(LocalDateTime.now(), 40_000L);
            em.flush();
            em.clear();

            List<CreatorReservationDto> cancelResult = orderAdvanceRepository.getReservationsByTicketDate(
                    performanceId, ticketDate.getId());

            assertThat(cancelResult).hasSize(1);
            CreatorReservationDto cancelDto = cancelResult.get(0);
            assertThat(cancelDto.getPaymentId()).isEqualTo(order.getPaymentKey());
            assertThat(cancelDto.getTicketOrderStatus()).isEqualTo(TicketOrderStatus.CANCEL);
            assertThat(cancelDto.getPaymentAmount()).isEqualTo(40_000L);  // 원금으로 복원(paidAmount 0 + cancelAmount 40_000)
            assertThat(cancelDto.getRefundAmount()).isEqualTo(40_000L);
            assertThat(cancelDto.getCancelFee()).isEqualTo(0L);
            assertThat(cancelDto.getPlatformFee()).isEqualTo(0L);
            assertThat(cancelDto.getFinalSettlementAmount()).isEqualTo(0L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getSessionOccupancy — 회차별 예매 현황 (재고 선점이 아닌 SUCCESS 확정분만 집계)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getSessionOccupancy — 회차별 예매 현황")
    class GetSessionOccupancy {

        @Test
        @DisplayName("SUCCESS 주문의 티켓 수량만 sold로 집계된다")
        void successOrders_soldEqualsTicketCount() {
            Order order = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(order, ticketInfoNormal, 3L);
            persistPurchaseLog(order, ticketInfoSecond, 2L);
            em.flush();
            em.clear();

            List<SessionOccupancyDto> result = orderAdvanceRepository.getSessionOccupancy(performanceId);

            assertThat(result).hasSize(1);
            SessionOccupancyDto dto = result.get(0);
            assertThat(dto.getTicketDateId()).isEqualTo(ticketDate.getId());
            assertThat(dto.getCapacity()).isEqualTo(100L);
            assertThat(dto.getSold()).isEqualTo(5L);
        }

        @Test
        @DisplayName("PENDING 주문(재고만 선점한 상태)은 sold에 포함되지 않는다 — amountLeft 차감분과 무관")
        void pendingOrder_excludedFromSold() {
            Order pending = persistOrder(member, ticketDate, TicketOrderStatus.PENDING);
            persistPurchaseLog(pending, ticketInfoNormal, 4L);
            em.flush();
            em.clear();

            List<SessionOccupancyDto> result = orderAdvanceRepository.getSessionOccupancy(performanceId);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getSold()).isEqualTo(0L);
        }

        @Test
        @DisplayName("CANCEL 주문은 sold에 포함되지 않는다")
        void cancelOrder_excludedFromSold() {
            Order cancel = persistOrder(member, ticketDate, TicketOrderStatus.CANCEL);
            persistPurchaseLog(cancel, ticketInfoNormal, 2L);
            em.flush();
            em.clear();

            List<SessionOccupancyDto> result = orderAdvanceRepository.getSessionOccupancy(performanceId);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getSold()).isEqualTo(0L);
        }

        @Test
        @DisplayName("SUCCESS·PENDING·CANCEL 주문 혼재 → sold는 SUCCESS 수량만 합산된다")
        void mixedStatuses_onlySuccessCounted() {
            Order success = persistOrder(member, ticketDate, TicketOrderStatus.SUCCESS);
            persistPurchaseLog(success, ticketInfoNormal, 3L);
            Order pending = persistOrder(member, ticketDate, TicketOrderStatus.PENDING);
            persistPurchaseLog(pending, ticketInfoNormal, 10L);
            Order cancel = persistOrder(member, ticketDate, TicketOrderStatus.CANCEL);
            persistPurchaseLog(cancel, ticketInfoNormal, 7L);
            em.flush();
            em.clear();

            List<SessionOccupancyDto> result = orderAdvanceRepository.getSessionOccupancy(performanceId);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getSold()).isEqualTo(3L);
        }

        @Test
        @DisplayName("주문이 없는 회차 → sold = 0, capacity = 시즌 좌석 수, occupancyRate = 0")
        void noOrders_soldZero() {
            em.flush();
            em.clear();

            List<SessionOccupancyDto> result = orderAdvanceRepository.getSessionOccupancy(performanceId);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getSold()).isEqualTo(0L);
            assertThat(result.get(0).getCapacity()).isEqualTo(100L);
            assertThat(result.get(0).getOccupancyRate()).isEqualTo(0.0);
        }

        @Test
        @DisplayName("여러 회차 → enableDate 오름차순으로 정렬되어 반환된다")
        void multipleSessions_orderedByEnableDateAsc() {
            TicketDate later = persistTicketDate(performance, ticketDate.getEnableDate().plusDays(3));
            TicketDate earlier = persistTicketDate(performance, ticketDate.getEnableDate().minusDays(3));
            em.flush();
            em.clear();

            List<Long> ids = orderAdvanceRepository.getSessionOccupancy(performanceId).stream()
                    .map(SessionOccupancyDto::getTicketDateId).toList();

            assertThat(ids).containsExactly(earlier.getId(), ticketDate.getId(), later.getId());
        }

        @Test
        @DisplayName("삭제된 공연은 결과에서 제외된다")
        void deletedPerformance_excluded() {
            Performance deletedPerf = persistPerformance();
            persistTicketDate(deletedPerf, LocalDateTime.now().plusDays(1));
            em.flush();

            Performance managedPerf = em.find(Performance.class, deletedPerf.getId());
            managedPerf.updateDeleted();
            em.flush();
            em.clear();

            List<SessionOccupancyDto> result = orderAdvanceRepository.getSessionOccupancy(deletedPerf.getId());

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("다른 공연의 회차는 결과에 포함되지 않는다")
        void otherPerformanceSessions_excluded() {
            Performance otherPerf = persistPerformance();
            persistTicketDate(otherPerf, LocalDateTime.now().plusDays(1));
            em.flush();
            em.clear();

            List<SessionOccupancyDto> result = orderAdvanceRepository.getSessionOccupancy(performanceId);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getTicketDateId()).isEqualTo(ticketDate.getId());
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  헬퍼 — 엔티티 생성·영속화
    // ══════════════════════════════════════════════════════════════════

    private Member persistMember(String email) {
        return em.persist(Member.builder()
                .email(email)
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Performance persistPerformance() {
        Performance perf = Performance.builder()
                .kopisId("KOPIS-" + UUID.randomUUID())
                .title(PERFORMANCE_TITLE)
                .venue_name(PERFORMANCE_VENUE)
                .posterUrl(PERFORMANCE_POSTER)
                .area("서울특별시")
                .member(creatorMember)
                .build();
        return em.persist(perf);
    }

    // 회차 정원은 회차가 속한 시즌의 좌석 수를 본다 — 공연마다 시즌 하나를 만들어 회차를 묶는다.
    private final java.util.Map<Long, PerformanceSeason> seasons = new java.util.HashMap<>();

    private PerformanceSeason seasonOf(Performance performance) {
        return seasons.computeIfAbsent(performance.getId(), id -> em.persist(PerformanceSeason.builder()
                .performance(performance)
                .seasonNo(1)
                .startDate(performance.getStart_date())
                .endDate(performance.getEnd_date())
                .ticketOpenDate(performance.getTicketOpenDate())
                .amount(100L)
                .build()));
    }

    private TicketDate persistTicketDate(Performance performance, LocalDateTime enableDate) {
        return em.persist(TicketDate.builder()
                .season(seasonOf(performance))
                .enableDate(enableDate)
                .amountLeft(50L)
                .build());
    }

    private TicketInfo persistTicketInfo(Performance performance, String type, Long price) {
        return em.persist(TicketInfo.builder()
                .season(seasonOf(performance))
                .ticketType(type)
                .price(price)
                .build());
    }

    private Order persistOrder(Member member, TicketDate ticketDate,
                                TicketOrderStatus status) {
        return persistOrder(member, performance, ticketDate, status);
    }

    private Order persistOrder(Member member, Performance performance, TicketDate ticketDate,
                                TicketOrderStatus status) {
        return em.persist(Order.builder()
                .member(member)
                .paymentKey("pk-" + UUID.randomUUID())
                .ticketDate(ticketDate)
                .performance(performance)
                .ticketOrderStatus(status)
                .build());
    }

    /** 정산 후보 쿼리 테스트 전용 — isOpenRun/end_date를 직접 제어할 수 있는 별도 공연을 만든다. */
    private Performance persistPerformance(boolean isOpenRun, LocalDateTime endDate) {
        Performance perf = Performance.builder()
                .kopisId("KOPIS-" + UUID.randomUUID())
                .title(PERFORMANCE_TITLE)
                .venue_name(PERFORMANCE_VENUE)
                .posterUrl(PERFORMANCE_POSTER)
                .area("서울특별시")
                .member(creatorMember)
                .isOpenRun(isOpenRun)
                .end_date(endDate)
                .build();
        return em.persist(perf);
    }

    private TicketPurChaseLog persistPurchaseLog(Order order, TicketInfo ticketInfo, Long count) {
        return em.persist(TicketPurChaseLog.builder()
                .order(order)
                .unitPrice(ticketInfo.getPrice())
                .ticketType(ticketInfo.getTicketType())
                .count(count)
                .build());
    }

    private Member persistReserver(String email, String phone) {
        Member m = em.persist(Member.builder()
                .email(email)
                .nickName("예매자")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
        m.updateVerificationInfo(phone, null, null, null, null, null, null);
        return m;
    }

    private Discount persistDiscount(Performance performance, DiscountType type, String value) {
        return em.persist(Discount.builder()
                .season(seasonOf(performance))
                .discountName("테스트 할인")
                .discountType(type)
                .discountValue(value)
                .build());
    }

    private Order persistOrderWithDiscount(Member member, TicketDate ticketDate,
                                           TicketOrderStatus status, Discount discount) {
        Order order = em.persist(Order.builder()
                .member(member)
                .paymentKey("pk-" + UUID.randomUUID())
                .ticketDate(ticketDate)
                .performance(performance)
                .ticketOrderStatus(status)
                .build());
        order.applyDiscountSnapshot(discount.getDiscountType(), discount.getDiscountValue());
        return order;
    }
}

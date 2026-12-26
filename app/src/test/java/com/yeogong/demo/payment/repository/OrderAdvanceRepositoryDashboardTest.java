package com.yeogong.demo.payment.repository;

import com.yeogong.demo.creator.dto.CreatorReservationDto;
import java.util.ArrayList;
import java.util.Map;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.genre.GenreAssociation;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.creator.ReservationHistorySortOption;
import com.yeogong.demo.creator.dto.CreatorReservationHistoryRowDto;
import com.yeogong.demo.creator.dto.CreatorReservationRowDto;
import com.yeogong.demo.creator.dto.DailyBookingTrendDto;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 창작자 대시보드({@code CreatorService#getDashboard})가 쓰는 쿼리 실제 DB 검증.
 * 특히 {@code findDdayDiffs}는 DB에서 date - date를 계산하면 Hibernate 6가 나노초 duration으로 바꿔 써서
 * "integer out of range"가 났던 쿼리라, 회차일과 결제일이 며칠 떨어진 경우를 그대로 재현한다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, OrderAdvanceRepositoryImpl.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("OrderAdvanceRepositoryImpl — 창작자 대시보드 쿼리 검증")
class OrderAdvanceRepositoryDashboardTest {

    @Autowired private TestEntityManager em;
    @Autowired private OrderAdvanceRepositoryImpl orderAdvanceRepository;
    @Autowired private GenreRepository genreRepository;

    private Member creator;
    private Member buyer;

    @BeforeEach
    void setUp() {
        creator = persistMember("creator@test.com", MemberType.CREATOR);
        buyer = persistMember("buyer@test.com", MemberType.AUDIENCE);
        em.flush();
    }

    @Test
    @DisplayName("countPaidOrdersByDday — 관람일과 결제일이 며칠 떨어져 있어도 일수(날짜 기준)별 주문 수를 센다 (integer out of range 회귀)")
    void countPaidOrdersByDday_countsByDayDifference() {
        Performance performance = persistPerformance("공연A", "서울특별시");
        LocalDateTime showTime = LocalDateTime.now().plusDays(40).withHour(19).withMinute(0).withSecond(0).withNano(0);
        TicketDate session = persistTicketDate(performance, showTime, 100L);

        persistPaidOrder(performance, session, showTime.minusDays(35).withHour(23));   // D-35
        persistPaidOrder(performance, session, showTime.minusDays(35).withHour(2));    // D-35 (같은 날 두 번째)
        persistPaidOrder(performance, session, showTime.minusDays(1).withHour(1));     // D-1 (시각이 아닌 날짜 기준)
        persistPaidOrder(performance, session, showTime.withHour(9));                  // D-0
        persistOrder(performance, session, TicketOrderStatus.PENDING, null);           // paidAt 없음 — 제외
        em.flush();
        em.clear();

        Map<Integer, Long> counts = orderAdvanceRepository.countPaidOrdersByDday(performance.getId());

        assertThat(counts).containsExactlyInAnyOrderEntriesOf(Map.of(35, 2L, 1, 1L, 0, 1L));
    }

    @Test
    @DisplayName("countPaidOrdersByDday — 결제 내역이 없으면 빈 결과")
    void countPaidOrdersByDday_noPaidOrders_returnsEmpty() {
        Performance performance = persistPerformance("공연B", "서울특별시");
        em.flush();
        em.clear();

        assertThat(orderAdvanceRepository.countPaidOrdersByDday(performance.getId())).isEmpty();
    }

    @Test
    @DisplayName("findDailyBookingTrend — 결제일(날짜)별 건수를 집계한다")
    void findDailyBookingTrend_groupsByPaidDate() {
        Performance performance = persistPerformance("공연C", "서울특별시");
        TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(10), 100L);

        LocalDateTime day1 = LocalDateTime.now().minusDays(3).withHour(10);
        LocalDateTime day2 = LocalDateTime.now().minusDays(2).withHour(15);
        persistPaidOrder(performance, session, day1);
        persistPaidOrder(performance, session, day1.plusHours(3));
        persistPaidOrder(performance, session, day2);
        em.flush();
        em.clear();

        List<DailyBookingTrendDto> trend = orderAdvanceRepository.findDailyBookingTrend(performance.getId());

        assertThat(trend).hasSize(2);
        assertThat(trend.get(0).getDate()).isEqualTo(day1.toLocalDate());
        assertThat(trend.get(0).getCount()).isEqualTo(2L);
        assertThat(trend.get(1).getDate()).isEqualTo(day2.toLocalDate());
        assertThat(trend.get(1).getCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("getSessionOccupancy / getOccupancyRate / getPeerPerformanceIds / getAvgOccupancyRate 가 오류 없이 실행된다")
    void benchmarkQueries_executeAgainstRealDb() {
        Performance mine = persistPerformance("내 공연", "서울특별시");
        Performance peer = persistPerformance("비교 공연", "서울특별시");
        // Genre는 다른 테스트 클래스·GenreInitializer와 공유하는 고정 카탈로그라, 무조건 persist하면
        // 같은 genre_type을 먼저 만든 쪽과 유니크 제약 충돌이 난다 — 있으면 재사용한다.
        GenreEntity genre = genreRepository.findByGenreType(GenreType.PLAY).orElseGet(() -> em.persist(GenreEntity.of(GenreType.PLAY)));
        em.persist(GenreAssociation.forPerformance(mine, genre));
        em.persist(GenreAssociation.forPerformance(peer, genre));

        TicketDate mySession = persistTicketDate(mine, LocalDateTime.now().plusDays(5), 60L);
        persistTicketDate(peer, LocalDateTime.now().plusDays(5), 90L);
        persistOrder(mine, mySession, TicketOrderStatus.SUCCESS, LocalDateTime.now());
        em.flush();
        em.clear();

        assertThat(orderAdvanceRepository.getSessionOccupancy(mine.getId())).hasSize(1);
        assertThat(orderAdvanceRepository.getOccupancyRate(mine.getId())).isBetween(0.0, 100.0);

        List<Long> peerIds = orderAdvanceRepository.getPeerPerformanceIds(
                List.of(GenreType.PLAY), Region.SEOUL, mine.getId());
        assertThat(peerIds).containsExactly(peer.getId());
        assertThat(orderAdvanceRepository.getAvgOccupancyRate(peerIds)).isBetween(0.0, 100.0);
        assertThat(orderAdvanceRepository.getAvgOccupancyRateBySeasons(List.of(seasonOf(peer).getId()))).isBetween(0.0, 100.0);
        assertThat(orderAdvanceRepository.getAvgOccupancyRateBySeasons(List.of())).isZero();
    }

    @Test
    @DisplayName("getMinMax — PENDING 주문의 orderId 범위를 오류 없이 반환한다")
    void getMinMax_executesAgainstRealDb() {
        Performance performance = persistPerformance("공연D", "서울특별시");
        TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
        persistOrder(performance, session, TicketOrderStatus.PENDING, null);
        em.flush();
        em.clear();

        assertThat(orderAdvanceRepository.getMinMax(LocalDateTime.now().plusDays(1))).isNotNull();
    }

    @Test
    @DisplayName("예매자 조회 쿼리(회차/공연/행 단위/이력) 4종이 실제 DB에서 오류 없이 실행된다")
    void reservationQueries_executeAgainstRealDb() {
        Performance performance = persistPerformance("공연E", "서울특별시");
        TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
        Order order = persistOrder(performance, session, TicketOrderStatus.SUCCESS, LocalDateTime.now());
        em.persist(TicketPurChaseLog.builder().order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(2L).build());
        em.flush();
        em.clear();

        assertThat(orderAdvanceRepository.getReservationsByTicketDate(performance.getId(), session.getId())).hasSize(1);
        assertThat(orderAdvanceRepository.getReservationsByPerformance(performance.getId(), null, null)).hasSize(1);
        assertThat(orderAdvanceRepository.getReservationsByPerformance(
                performance.getId(), LocalDateTime.now(), LocalDateTime.now().plusDays(10))).hasSize(1);
        assertThat(orderAdvanceRepository.getReservationRows(performance.getId(), session.getId(), 0L, null).reservations)
                .hasSize(1);
        assertThat(orderAdvanceRepository.getReservationHistoryRowsForCreator(
                creator.getId(), null, 0L, null, null).reservations).hasSize(1);
    }

    @Test
    @DisplayName("CSV 묶음 반출 — 묶음으로 나눠 읽어도 한 번에 읽은 결과와 같은 행이 주문 id 순으로 빠짐없이 나온다")
    void forEachReservationChunk_matchesFullQueryInOrder() {
        Performance performance = persistPerformance("공연K", "서울특별시");
        TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
        for (int i = 0; i < 5; i++) {
            Order order = persistOrder(performance, session,
                    i % 2 == 0 ? TicketOrderStatus.SUCCESS : TicketOrderStatus.CANCEL, LocalDateTime.now());
            // 티켓 종류가 둘인 주문 — 묶음 조회에서도 GROUP BY로 주문 한 행으로 합쳐져야 한다
            em.persist(TicketPurChaseLog.builder().order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build());
            em.persist(TicketPurChaseLog.builder().order(order).unitPrice(8_000L).ticketType(TicketType.NORMAL).count(2L).build());
        }
        persistOrder(performance, session, TicketOrderStatus.PENDING, null); // 결제대기 — 제외
        em.flush();
        em.clear();

        List<CreatorReservationDto> full = orderAdvanceRepository.getReservationsByTicketDate(performance.getId(), session.getId());
        List<List<CreatorReservationDto>> chunks = new ArrayList<>();
        orderAdvanceRepository.forEachReservationChunkByTicketDate(performance.getId(), session.getId(), 2, chunks::add);

        assertThat(chunks).extracting(List::size).containsExactly(2, 2, 1);
        assertThat(chunks.stream().flatMap(List::stream).map(CreatorReservationDto::getPaymentId).toList())
                .containsExactlyElementsOf(full.stream().map(CreatorReservationDto::getPaymentId).toList());
        assertThat(full).hasSize(5).allSatisfy(r -> assertThat(r.getTotalTicketCount()).isEqualTo(3L));

        List<List<CreatorReservationDto>> perfChunks = new ArrayList<>();
        orderAdvanceRepository.forEachReservationChunkByPerformance(performance.getId(), null, null, 3, perfChunks::add);
        assertThat(perfChunks).extracting(List::size).containsExactly(3, 2);
    }

    @Test
    @DisplayName("수령 여부 필터(ticketReceived)를 지정하면 SUCCESS 티켓만, 생략하면 SUCCESS·CANCEL 전체가 나온다")
    void ticketReceivedFilter_successOnly() {
        Performance performance = persistPerformance("공연R", "서울특별시");
        TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
        Order success = persistOrder(performance, session, TicketOrderStatus.SUCCESS, LocalDateTime.now());
        Order cancel = persistOrder(performance, session, TicketOrderStatus.CANCEL, LocalDateTime.now());
        em.persist(TicketPurChaseLog.builder().order(success).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build());
        em.persist(TicketPurChaseLog.builder().order(cancel).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build());
        em.flush();
        em.clear();

        assertThat(orderAdvanceRepository.getReservationRows(performance.getId(), session.getId(), 0L, false).reservations)
                .extracting(CreatorReservationRowDto::getOrderId).containsExactly(success.getOrderId());
        assertThat(orderAdvanceRepository.getReservationRows(performance.getId(), session.getId(), 0L, null).reservations)
                .hasSize(2);
        assertThat(orderAdvanceRepository.getReservationHistoryRowsForCreator(
                creator.getId(), performance.getId(), 0L, false, null).reservations).hasSize(1);
        assertThat(orderAdvanceRepository.getReservationHistoryRowsForCreator(
                creator.getId(), performance.getId(), 0L, null, null).reservations).hasSize(2);
    }

    @Test
    @DisplayName("취소 주문은 count가 0으로 바뀌어도 예매자 목록·CSV 수량은 원래 매수(originalCount)로 나온다")
    void cancelledOrder_showsOriginalCount() {
        Performance performance = persistPerformance("공연O", "서울특별시");
        TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
        Order cancel = persistOrder(performance, session, TicketOrderStatus.CANCEL, LocalDateTime.now());
        TicketPurChaseLog log = TicketPurChaseLog.builder().order(cancel).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(3L).build();
        log.updateCount(0L); // 취소 시 재고 복원으로 count만 0이 된 상태를 재현
        em.persist(log);
        em.flush();
        em.clear();

        assertThat(orderAdvanceRepository.getReservationRows(performance.getId(), session.getId(), 0L, null).reservations)
                .extracting(CreatorReservationRowDto::getTicketCount).containsExactly(3L);
        assertThat(orderAdvanceRepository.getReservationsByTicketDate(performance.getId(), session.getId()))
                .extracting(r -> r.getTotalTicketCount()).containsExactly(3L);
        // 판매 집계는 기존대로 SUCCESS의 count만 센다 — 취소분은 0
        assertThat(orderAdvanceRepository.getSessionOccupancy(performance.getId()))
                .allSatisfy(o -> assertThat(o.getSold()).isZero());
    }

    @Test
    @DisplayName("시즌 정산 후보 집계 쿼리가 실제 DB에서 오류 없이 실행된다")
    void settlementCandidateQueries_executeAgainstRealDb() {
        Performance ended = persistEndedPerformance("종료 공연");
        TicketDate session = persistTicketDate(ended, LocalDateTime.now().minusDays(5), 100L);
        persistOrder(ended, session, TicketOrderStatus.SUCCESS, LocalDateTime.now().minusDays(10));
        em.flush();
        em.clear();

        assertThat(orderAdvanceRepository.getSettlementCandidatesForTicketDates(List.of(session.getId()))).hasSize(1);
        assertThat(orderAdvanceRepository.getOrderAggsForSummary(ended.getId(), session.getId())).hasSize(1);
    }

    @Nested
    @DisplayName("할인별 수량(discountSummary) — 예매자 목록 / CSV 조회")
    class DiscountSummary {

        private Performance performance;
        private TicketDate session;
        private Discount veteran;
        private Discount student;

        @BeforeEach
        void setUpDiscounts() {
            performance = persistPerformance("할인공연", "서울특별시");
            session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
            veteran = persistDiscount("국가유공자", DiscountType.PERCENT, "50");
            student = persistDiscount("학생", DiscountType.FIXED, "3000");
        }

        @Test
        @DisplayName("주문별로 구매 로그 id 순서대로 할인 매수를 합쳐 내려주고, 할인이 없는 주문은 null이다")
        void summaryPerOrder_inLogIdOrder() {
            Order mixed = persistOrder(performance, session, TicketOrderStatus.SUCCESS, LocalDateTime.now());
            TicketPurChaseLog first = persistLog(mixed, veteran, 1L);
            persistLog(mixed, student, 1L);
            persistLog(mixed, veteran, 1L);
            persistLog(mixed, null, 4L); // 같은 주문의 할인 미적용 매수는 세지 않는다
            Order plain = persistOrder(performance, session, TicketOrderStatus.SUCCESS, LocalDateTime.now());
            persistLog(plain, null, 2L);
            Object firstLogId = em.getId(first);
            em.flush();
            em.clear();
            // 첫 행을 다시 써서 물리적 저장 순서를 맨 뒤로 보낸다 — 정렬이 없으면 "학생"이 먼저 나올 수 있다.
            em.getEntityManager().createNativeQuery("UPDATE ticket_pur_chase_log SET count = count WHERE id = ?1")
                    .setParameter(1, firstLogId).executeUpdate();

            assertThat(rows()).extracting(CreatorReservationRowDto::getDiscountSummary)
                    .containsExactly("국가유공자2 / 학생1", null);
            assertThat(orderAdvanceRepository.getReservationsByTicketDate(performance.getId(), session.getId()))
                    .extracting(CreatorReservationDto::getDiscountSummary)
                    .containsExactly("국가유공자2 / 학생1", null);
            assertThat(orderAdvanceRepository.getReservationsByPerformance(performance.getId(), null, null))
                    .extracting(CreatorReservationDto::getDiscountSummary)
                    .containsExactly("국가유공자2 / 학생1", null);
        }

        @Test
        @DisplayName("취소 주문은 count가 0이어도 예매 시점 매수(originalCount)로 센다")
        void cancelledOrder_usesOriginalCount() {
            Order cancel = persistOrder(performance, session, TicketOrderStatus.CANCEL, LocalDateTime.now());
            persistLog(cancel, student, 3L).updateCount(0L);
            em.flush();
            em.clear();

            assertThat(rows()).extracting(CreatorReservationRowDto::getDiscountSummary).containsExactly("학생3");
            assertThat(orderAdvanceRepository.getReservationsByTicketDate(performance.getId(), session.getId()))
                    .extracting(CreatorReservationDto::getDiscountSummary).containsExactly("학생3");
        }

        @Test
        @DisplayName("CSV 묶음 반출 — 묶음이 나뉘어도 각 주문에 자기 할인 요약이 붙는다")
        void chunkedExport_keepsSummaryPerOrder() {
            persistDiscountedOrders(5);

            List<CreatorReservationDto> byDate = new ArrayList<>();
            orderAdvanceRepository.forEachReservationChunkByTicketDate(
                    performance.getId(), session.getId(), 2, byDate::addAll);
            List<CreatorReservationDto> byPerformance = new ArrayList<>();
            orderAdvanceRepository.forEachReservationChunkByPerformance(
                    performance.getId(), null, null, 2, byPerformance::addAll);

            assertThat(byDate).extracting(CreatorReservationDto::getDiscountSummary)
                    .containsExactly("학생1", "학생2", "학생3", "학생4", "학생5");
            assertThat(byPerformance).extracting(CreatorReservationDto::getDiscountSummary)
                    .containsExactly("학생1", "학생2", "학생3", "학생4", "학생5");
        }

        @Test
        @DisplayName("예매자 목록 — 페이지가 나뉘어도 각 주문에 자기 할인 요약이 붙는다")
        void pagedRows_keepSummaryPerOrder() {
            persistDiscountedOrders(11);

            List<CreatorReservationRowDto> firstPage = rows();
            List<CreatorReservationRowDto> secondPage = orderAdvanceRepository.getReservationRows(
                    performance.getId(), session.getId(), firstPage.get(firstPage.size() - 1).getOrderId(), null).reservations;

            assertThat(firstPage).extracting(CreatorReservationRowDto::getDiscountSummary)
                    .containsExactly("학생1", "학생2", "학생3", "학생4", "학생5",
                            "학생6", "학생7", "학생8", "학생9", "학생10");
            assertThat(secondPage).extracting(CreatorReservationRowDto::getDiscountSummary).containsExactly("학생11");
        }

        private List<CreatorReservationRowDto> rows() {
            return orderAdvanceRepository.getReservationRows(performance.getId(), session.getId(), 0L, null).reservations;
        }

        /** i번째 주문은 학생 할인 i장 — 요약이 다른 주문에 붙으면 매수로 드러난다. */
        private void persistDiscountedOrders(int orderCount) {
            for (long i = 1; i <= orderCount; i++) {
                persistLog(persistOrder(performance, session, TicketOrderStatus.SUCCESS, LocalDateTime.now()), student, i);
            }
            em.flush();
            em.clear();
        }

        private Discount persistDiscount(String name, DiscountType type, String value) {
            return em.persist(Discount.builder()
                    .season(seasonOf(performance))
                    .discountName(name)
                    .discountType(type)
                    .discountValue(value)
                    .build());
        }

        private TicketPurChaseLog persistLog(Order order, Discount discount, long count) {
            TicketPurChaseLog log = TicketPurChaseLog.builder()
                    .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(count).build();
            log.recordDiscount(discount, discount == null ? 0L : 1_000L * count);
            return em.persist(log);
        }
    }

    @Nested
    @DisplayName("예매자(buyer) 컬럼 단일화 — getReservationRows / getReservationHistoryRowsForCreator")
    class BuyerColumnUnification {

        @Test
        @DisplayName("getReservationRows — recordBuyerInfo로 기록된 예매자 이름·연락처가 그대로 반환되고, " +
                "결제한 member 본인 이름으로는 대체되지 않는다")
        void getReservationRows_returnsBuyerInfo_notPayingMember() {
            Member reserver = persistMember("reserver1@test.com", MemberType.AUDIENCE);
            reserver.updateVerificationInfo("010-0000-0000", "결제자본인", null, null, null, null, null);
            Performance performance = persistPerformance("버퍼공연A", "서울특별시");
            TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
            Order order = Order.builder()
                    .member(reserver)
                    .paymentKey("pk-" + UUID.randomUUID())
                    .performance(performance)
                    .ticketDate(session)
                    .ticketOrderStatus(TicketOrderStatus.SUCCESS)
                    .build();
            order.recordBuyerInfo("예매자본인", null, "buyer@test.com", "010-1111-2222");
            em.persist(order);
            em.persist(TicketPurChaseLog.builder().order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build());
            em.flush();
            em.clear();

            List<CreatorReservationRowDto> result = orderAdvanceRepository
                    .getReservationRows(performance.getId(), session.getId(), 0L, null).reservations;

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getReserverName()).isEqualTo("예매자본인");
            assertThat(result.get(0).getReserverPhone()).isEqualTo("***-****-2222");
        }

        @Test
        @DisplayName("getReservationRows — buyer_name 기록이 없는 과거 주문은 이름 null, 연락처는 \"****\"로 반환된다 " +
                "(결제한 member 정보로 대체하지 않음)")
        void getReservationRows_legacyOrderWithoutBuyerInfo_nameNullPhoneMasked() {
            Member reserver = persistMember("reserver2@test.com", MemberType.AUDIENCE);
            reserver.updateVerificationInfo("010-9999-8888", "결제자본인2", null, null, null, null, null);
            Performance performance = persistPerformance("버퍼공연B", "서울특별시");
            TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
            Order order = Order.builder()
                    .member(reserver)
                    .paymentKey("pk-" + UUID.randomUUID())
                    .performance(performance)
                    .ticketDate(session)
                    .ticketOrderStatus(TicketOrderStatus.SUCCESS)
                    .build();
            em.persist(order);
            em.persist(TicketPurChaseLog.builder().order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build());
            em.flush();
            em.clear();

            List<CreatorReservationRowDto> result = orderAdvanceRepository
                    .getReservationRows(performance.getId(), session.getId(), 0L, null).reservations;

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getReserverName()).isNull();
            assertThat(result.get(0).getReserverPhone()).isEqualTo("****");
        }

        @Test
        @DisplayName("getReservationHistoryRowsForCreator — recordBuyerInfo로 기록된 예매자 이름·연락처가 그대로 반환된다")
        void getReservationHistoryRowsForCreator_returnsBuyerInfo() {
            Member reserver = persistMember("reserver3@test.com", MemberType.AUDIENCE);
            reserver.updateVerificationInfo("010-0000-0001", "결제자본인3", null, null, null, null, null);
            Performance performance = persistPerformance("버퍼공연C", "서울특별시");
            TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);
            Order order = Order.builder()
                    .member(reserver)
                    .paymentKey("pk-" + UUID.randomUUID())
                    .performance(performance)
                    .ticketDate(session)
                    .ticketOrderStatus(TicketOrderStatus.SUCCESS)
                    .build();
            order.recordBuyerInfo("통합목록예매자", null, "history@test.com", "010-3333-4444");
            em.persist(order);
            em.persist(TicketPurChaseLog.builder().order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build());
            em.flush();
            em.clear();

            List<CreatorReservationHistoryRowDto> result = orderAdvanceRepository
                    .getReservationHistoryRowsForCreator(creator.getId(), null, 0L, null, null).reservations;

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getReserverName()).isEqualTo("통합목록예매자");
            assertThat(result.get(0).getReserverPhone()).isEqualTo("***-****-4444");
        }

        @Test
        @DisplayName("getReservationHistoryRowsForCreator — BUYER_NAME_ASC 정렬은 buyerName 가나다순이고, " +
                "buyerName이 없는 과거 주문은 맨 뒤로 간다")
        void getReservationHistoryRowsForCreator_buyerNameAscSort_nullsLast() {
            Performance performance = persistPerformance("버퍼공연D", "서울특별시");
            TicketDate session = persistTicketDate(performance, LocalDateTime.now().plusDays(5), 100L);

            Order dana = persistOrderWithBuyerName(performance, session, "다나");
            Order gana = persistOrderWithBuyerName(performance, session, "가나");
            Order noBuyerName = persistOrderWithBuyerName(performance, session, null);
            em.flush();
            em.clear();

            List<CreatorReservationHistoryRowDto> result = orderAdvanceRepository.getReservationHistoryRowsForCreator(
                    creator.getId(), null, 0L, null, ReservationHistorySortOption.BUYER_NAME_ASC).reservations;

            assertThat(result).extracting(CreatorReservationHistoryRowDto::getOrderId)
                    .containsExactly(gana.getOrderId(), dana.getOrderId(), noBuyerName.getOrderId());
        }

        private Order persistOrderWithBuyerName(Performance performance, TicketDate session, String buyerName) {
            Member reserver = persistMember("buyername-" + UUID.randomUUID() + "@test.com", MemberType.AUDIENCE);
            Order order = Order.builder()
                    .member(reserver)
                    .paymentKey("pk-" + UUID.randomUUID())
                    .performance(performance)
                    .ticketDate(session)
                    .ticketOrderStatus(TicketOrderStatus.SUCCESS)
                    .build();
            if (buyerName != null) {
                order.recordBuyerInfo(buyerName, null, "x@test.com", "010-0000-0000");
            }
            em.persist(order);
            em.persist(TicketPurChaseLog.builder().order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build());
            return order;
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  헬퍼
    // ══════════════════════════════════════════════════════════════════

    private Member persistMember(String email, MemberType type) {
        return em.persist(Member.builder()
                .email(email)
                .nickName("테스터-" + UUID.randomUUID())
                .loginType(LoginType.LOCAL)
                .memberType(type)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Performance persistPerformance(String title, String area) {
        return em.persist(Performance.builder()
                .title(title)
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().minusDays(1))
                .end_date(LocalDateTime.now().plusDays(60))
                .area(area)
                .isOpenRun(false)
                .member(creator)
                .runTime("120분")
                .ageLimit(0)
                .price(10_000L)
                .build());
    }

    private Performance persistEndedPerformance(String title) {
        return em.persist(Performance.builder()
                .title(title)
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().minusDays(30))
                .end_date(LocalDateTime.now().minusDays(1))
                .area("서울특별시")
                .isOpenRun(false)
                .member(creator)
                .runTime("120분")
                .ageLimit(0)
                .price(10_000L)
                .build());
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
                .build()));
    }

    private TicketDate persistTicketDate(Performance performance, LocalDateTime enableDate, Long amountLeft) {
        return em.persist(TicketDate.builder()
                .season(seasonOf(performance))
                .enableDate(enableDate)
                .amountLeft(amountLeft)
                .build());
    }

    private Order persistOrder(Performance performance, TicketDate ticketDate, TicketOrderStatus status, LocalDateTime paidAt) {
        Order order = Order.builder()
                .member(buyer)
                .paymentKey("pk-" + UUID.randomUUID())
                .performance(performance)
                .ticketDate(ticketDate)
                .ticketOrderStatus(status)
                .build();
        order.recordPaidAmount(10_000L);
        if (paidAt != null) {
            order.updatePaidAt(paidAt);
        }
        return em.persist(order);
    }

    private Order persistPaidOrder(Performance performance, TicketDate ticketDate, LocalDateTime paidAt) {
        return persistOrder(performance, ticketDate, TicketOrderStatus.SUCCESS, paidAt);
    }
}

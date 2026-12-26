package com.yeogong.demo.admin.repository;

import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.admin.dto.AdminDashboardResponse;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.admin.dto.AdminMonthlyRawDto;
import com.yeogong.demo.ticket.TicketType;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AdminRepository#getDashboard()} 실제 쿼리 검증.
 *
 * <p>Order/Member/Performance 3개 엔티티에 걸친 서로 독립적인 집계라, 지표별로 필요한 최소
 * 픽스처만 심어두고 정확히 그 값만 반환하는지 확인한다. 실 Postgres(Replace.NONE)를 쓰는 이유는
 * QueryDSL 조건(오늘 날짜 범위, KOPIS 제외·종료일 기준 판매중 판정 등)이 mock으로는 검증되지
 * 않기 때문이다. 각 테스트는 {@code @DataJpaTest} 기본 트랜잭션 롤백으로 격리되므로 전역 카운트
 * 쿼리라도 다른 테스트의 데이터와 섞이지 않는다.</p>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdminRepository.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("AdminRepository — getDashboard 실제 쿼리 검증")
class AdminRepositoryDashboardTest {

    @Autowired private TestEntityManager em;
    @Autowired private AdminRepository adminRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Member creator;

    @BeforeEach
    void setUp() {
        creator = persistMember("creator@test.com", MemberType.CREATOR, MemberStatus.COMPLETE);
        em.flush();
    }

    // ════════════════════════════════════════════════════════════════════
    //  todaySalesCount — 오늘 생성되어 SUCCESS 처리된 주문 수
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("todaySalesCount")
    class TodaySalesCount {

        @Test
        @DisplayName("오늘 생성된 SUCCESS 주문만 카운트하고 PENDING/FAIL/CANCEL은 제외한다")
        void countsOnlySuccessOrders() {
            Performance performance = persistPerformance("공연A", LocalDateTime.now().minusDays(1),
                    LocalDateTime.now().plusDays(10), false);
            TicketDate ticketDate = persistTicketDate(performance, LocalDateTime.now().plusDays(5));
            Member buyer = persistMember("buyer1@test.com", MemberType.AUDIENCE, MemberStatus.COMPLETE);

            persistOrder(buyer, performance, ticketDate, TicketOrderStatus.SUCCESS);
            persistOrder(buyer, performance, ticketDate, TicketOrderStatus.SUCCESS);
            persistOrder(buyer, performance, ticketDate, TicketOrderStatus.PENDING);
            persistOrder(buyer, performance, ticketDate, TicketOrderStatus.FAIL);
            persistOrder(buyer, performance, ticketDate, TicketOrderStatus.CANCEL);
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getTodaySalesCount()).isEqualTo(2L);
        }

        @Test
        @DisplayName("어제 생성된 SUCCESS 주문은 카운트에서 제외된다")
        void excludesOrdersCreatedYesterday() {
            Performance performance = persistPerformance("공연B", LocalDateTime.now().minusDays(1),
                    LocalDateTime.now().plusDays(10), false);
            TicketDate ticketDate = persistTicketDate(performance, LocalDateTime.now().plusDays(5));
            Member buyer = persistMember("buyer2@test.com", MemberType.AUDIENCE, MemberStatus.COMPLETE);

            persistOrder(buyer, performance, ticketDate, TicketOrderStatus.SUCCESS);
            Order yesterday = persistOrder(buyer, performance, ticketDate, TicketOrderStatus.SUCCESS);
            em.flush();
            backdateCreateDate(yesterday.getOrderId(), LocalDateTime.now().minusDays(1));
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getTodaySalesCount()).isEqualTo(1L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  todayRevenue — 오늘 SUCCESS(paidAt)/CANCEL(cancelAt) 처리된 주문의 paidAmount 합
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("todayRevenue")
    class TodayRevenue {

        @Test
        @DisplayName("오늘 SUCCESS 처리(paidAt=오늘)된 주문의 paidAmount를 합산한다")
        void sumsSuccessOrdersPaidToday() {
            Performance performance = persistPerformance("공연C", LocalDateTime.now().minusDays(1),
                    LocalDateTime.now().plusDays(10), false);
            TicketDate ticketDate = persistTicketDate(performance, LocalDateTime.now().plusDays(5));
            Member buyer = persistMember("buyer3@test.com", MemberType.AUDIENCE, MemberStatus.COMPLETE);

            Order success = persistOrder(buyer, performance, ticketDate, TicketOrderStatus.SUCCESS);
            success.recordPaidAmount(15_000L);
            success.updatePaidAt(LocalDateTime.now());
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getTodayRevenue()).isEqualTo(15_000L);
        }

        @Test
        @DisplayName("오늘 CANCEL 처리(cancelAt=오늘)된 주문은 환불 후 남은 paidAmount로 합산된다")
        void sumsCancelledOrdersUsingRemainingPaidAmount() {
            Performance performance = persistPerformance("공연D", LocalDateTime.now().minusDays(1),
                    LocalDateTime.now().plusDays(10), false);
            TicketDate ticketDate = persistTicketDate(performance, LocalDateTime.now().plusDays(5));
            Member buyer = persistMember("buyer4@test.com", MemberType.AUDIENCE, MemberStatus.COMPLETE);

            Order cancel = persistOrder(buyer, performance, ticketDate, TicketOrderStatus.SUCCESS);
            cancel.recordPaidAmount(10_000L);
            // 부분 환불(7,000원)만 취소 처리 — applyCancellation은 paidAmount -= refundAmount 이므로 3,000원이 남는다.
            cancel.cancelOrder(LocalDateTime.now(), 7_000L);
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getTodayRevenue()).isEqualTo(3_000L);
        }

        @Test
        @DisplayName("PENDING/FAIL 주문은 매출 합계에서 제외된다")
        void excludesPendingAndFailOrders() {
            Performance performance = persistPerformance("공연E", LocalDateTime.now().minusDays(1),
                    LocalDateTime.now().plusDays(10), false);
            TicketDate ticketDate = persistTicketDate(performance, LocalDateTime.now().plusDays(5));
            Member buyer = persistMember("buyer5@test.com", MemberType.AUDIENCE, MemberStatus.COMPLETE);

            Order pending = persistOrder(buyer, performance, ticketDate, TicketOrderStatus.PENDING);
            pending.recordPaidAmount(20_000L);
            persistOrder(buyer, performance, ticketDate, TicketOrderStatus.FAIL);
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getTodayRevenue()).isEqualTo(0L);
        }

        @Test
        @DisplayName("paidAt이 어제인 SUCCESS 주문은 오늘 매출에서 제외된다")
        void excludesSuccessOrdersPaidYesterday() {
            Performance performance = persistPerformance("공연F", LocalDateTime.now().minusDays(1),
                    LocalDateTime.now().plusDays(10), false);
            TicketDate ticketDate = persistTicketDate(performance, LocalDateTime.now().plusDays(5));
            Member buyer = persistMember("buyer6@test.com", MemberType.AUDIENCE, MemberStatus.COMPLETE);

            Order success = persistOrder(buyer, performance, ticketDate, TicketOrderStatus.SUCCESS);
            success.recordPaidAmount(9_000L);
            success.updatePaidAt(LocalDateTime.now().minusDays(1));
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getTodayRevenue()).isEqualTo(0L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  activeAudienceCount / activeCreatorCount — memberStatus != DELETED (탈퇴 제외) 현재 가입자 수
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("activeAudienceCount / activeCreatorCount")
    class ActiveMemberCounts {

        @Test
        @DisplayName("DELETED(탈퇴) 회원은 제외하고, 그 외 상태는 유형별로 전부 카운트한다")
        void excludesDeleted_countsAllOtherStatusesByType() {
            persistMember("audience1@test.com", MemberType.AUDIENCE, MemberStatus.COMPLETE);
            persistMember("audience2@test.com", MemberType.AUDIENCE, MemberStatus.FROZEN);
            persistMember("withdrawnAudience@test.com", MemberType.AUDIENCE, MemberStatus.DELETED);
            persistMember("creatorPending@test.com", MemberType.CREATOR, MemberStatus.PENDING);
            persistMember("creatorBanned@test.com", MemberType.CREATOR, MemberStatus.BANNED);
            persistMember("withdrawnCreator@test.com", MemberType.CREATOR, MemberStatus.DELETED);
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            // AUDIENCE: COMPLETE 1명 + FROZEN 1명 = 2명 (DELETED 1명 제외)
            assertThat(result.getActiveAudienceCount()).isEqualTo(2L);
            // CREATOR: setUp()에서 만든 creator(COMPLETE) 1명 + PENDING 1명 + BANNED 1명 = 3명 (DELETED 1명 제외)
            assertThat(result.getActiveCreatorCount()).isEqualTo(3L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  pendingCreatorCount — memberType == CREATOR && memberStatus == PENDING
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("pendingCreatorCount")
    class PendingCreatorCount {

        @Test
        @DisplayName("CREATOR + PENDING만 카운트하고 그 외 조합은 제외한다")
        void countsOnlyPendingCreators() {
            persistMember("pendingCreator1@test.com", MemberType.CREATOR, MemberStatus.PENDING);
            persistMember("pendingCreator2@test.com", MemberType.CREATOR, MemberStatus.PENDING);
            persistMember("pendingAudience@test.com", MemberType.AUDIENCE, MemberStatus.PENDING);
            persistMember("completeCreator@test.com", MemberType.CREATOR, MemberStatus.COMPLETE);
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getPendingCreatorCount()).isEqualTo(2L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  onSalePerformanceCount
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("onSalePerformanceCount")
    class OnSalePerformanceCount {

        @Test
        @DisplayName("일반 공연은 start_date~end_date 사이에 현재 시각이 포함될 때만 카운트한다")
        void normalPerformance_countedOnlyWithinDateRange() {
            LocalDateTime now = LocalDateTime.now();
            persistPerformance("진행중", now.minusDays(5), now.plusDays(5), false);
            persistPerformance("아직시작안함", now.plusDays(1), now.plusDays(10), false);
            persistPerformance("이미종료", now.minusDays(10), now.minusDays(1), false);
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getOnSalePerformanceCount()).isEqualTo(1L);
        }

        @Test
        @DisplayName("KOPIS 연동 공연은 진행 기간과 무관하게 판매중 공연 수에서 제외한다")
        void kopisPerformance_excluded() {
            LocalDateTime now = LocalDateTime.now();
            persistPerformance("창작자공연", now.minusDays(5), now.plusDays(5), false);
            persistPerformance("KOPIS공연", now.minusDays(5), now.plusDays(5), false, "KOPIS-" + UUID.randomUUID());
            persistPerformance("KOPIS오픈런", now.minusDays(5), null, true, "KOPIS-" + UUID.randomUUID());
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getOnSalePerformanceCount()).isEqualTo(1L);
        }

        @Test
        @DisplayName("오픈런도 마지막 시즌 종료일(end_date)이 지났으면 판매중에서 제외한다")
        void openRunPerformance_endedSeasonsExcluded() {
            LocalDateTime now = LocalDateTime.now();
            persistPerformance("시즌진행중오픈런", now.minusDays(30), now.plusDays(10), true);
            persistPerformance("시즌모두종료오픈런", now.minusDays(60), now.minusDays(1), true);
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getOnSalePerformanceCount()).isEqualTo(1L);
        }

        @Test
        @DisplayName("삭제된 공연은 진행 기간과 무관하게 카운트에서 제외된다")
        void deletedPerformance_alwaysExcluded() {
            LocalDateTime now = LocalDateTime.now();
            Performance deleted = persistPerformance("삭제된진행중공연", now.minusDays(1), now.plusDays(10), false);
            deleted.updateDeleted();
            em.flush();
            em.clear();

            AdminDashboardResponse result = adminRepository.getDashboard();

            assertThat(result.getOnSalePerformanceCount()).isEqualTo(0L);
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  getMonthlyRevenue — 월별 결제·취소 금액
    // ══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getMonthlyRevenue")
    class MonthlyRevenue {

        @Test
        @DisplayName("결제 금액은 SUCCESS 주문의 실제 결제액(paidAmount), 취소 금액은 CANCEL 주문의 실제 환불액(cancelAmount)으로 " +
                "집계되고, 티켓 종류가 여러 개여도 중복 합산되지 않는다")
        void amounts_useActualOrderAmounts() {
            Performance performance = persistPerformance("월별공연", LocalDateTime.now().minusDays(1),
                    LocalDateTime.now().plusDays(10), false);
            TicketDate ticketDate = persistTicketDate(performance, LocalDateTime.now().plusDays(5));
            Member buyer = persistMember("monthly@test.com", MemberType.AUDIENCE, MemberStatus.COMPLETE);
            LocalDateTime now = LocalDateTime.now();

            // 정가 2만+1만, 할인 후 실제 결제 27,000원 — 티켓 종류 2개(로그 2행)
            Order success = persistOrder(buyer, performance, ticketDate, TicketOrderStatus.SUCCESS);
            success.recordPaidAmount(27_000L);
            success.updatePaidAt(now);
            em.persist(TicketPurChaseLog.builder().order(success).unitPrice(10_000L)
                    .ticketType(TicketType.NORMAL).count(2L).build());
            em.persist(TicketPurChaseLog.builder().order(success).unitPrice(10_000L)
                    .ticketType(TicketType.NORMAL).count(1L).build());

            // 결제 3만 원, 환불 정책으로 21,000원만 실제 환불
            Order cancel = persistOrder(buyer, performance, ticketDate, TicketOrderStatus.SUCCESS);
            cancel.recordPaidAmount(30_000L);
            cancel.cancelOrder(now, 21_000L);
            TicketPurChaseLog cancelLog = TicketPurChaseLog.builder().order(cancel).unitPrice(10_000L)
                    .ticketType(TicketType.NORMAL).count(3L).build();
            cancelLog.updateCount(0L);
            em.persist(cancelLog);

            // 결제 실패 — 금액 0으로 고정되고 집계 대상도 아님
            Order fail = persistOrder(buyer, performance, ticketDate, TicketOrderStatus.PENDING);
            fail.recordPaidAmount(50_000L);
            fail.failPaymentWithFullRefund();
            em.flush();
            em.clear();

            List<AdminMonthlyRawDto> rows = adminRepository.getMonthlyRevenue(now.getYear(), now.getMonthValue());

            AdminMonthlyRawDto row = rows.stream()
                    .filter(r -> r.getPerformanceId().equals(performance.getId()))
                    .findFirst().orElseThrow();
            assertThat(row.getPaymentAmount()).isEqualTo(27_000L);
            assertThat(row.getCancelAmount()).isEqualTo(21_000L);
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  헬퍼 — 엔티티 생성·영속화
    // ══════════════════════════════════════════════════════════════════

    private Member persistMember(String email, MemberType type, MemberStatus status) {
        return em.persist(Member.builder()
                .email(email)
                .nickName("테스터-" + UUID.randomUUID())
                .loginType(LoginType.LOCAL)
                .memberType(type)
                .memberStatus(status)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Performance persistPerformance(String title, LocalDateTime startDate, LocalDateTime endDate,
                                            boolean isOpenRun) {
        return persistPerformance(title, startDate, endDate, isOpenRun, null);
    }

    private Performance persistPerformance(String title, LocalDateTime startDate, LocalDateTime endDate,
                                            boolean isOpenRun, String kopisId) {
        Performance performance = Performance.builder()
                .kopisId(kopisId)
                .title(title)
                .venue_name("테스트 극장")
                .start_date(startDate)
                .end_date(endDate)
                .area("서울특별시")
                .isOpenRun(isOpenRun)
                .member(creator)
                .runTime("120분")
                .ageLimit(0)
                .price(10_000L)
                .build();
        return em.persist(performance);
    }

    private TicketDate persistTicketDate(Performance performance, LocalDateTime enableDate) {
        return em.persist(TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), performance))
                .enableDate(enableDate)
                .amountLeft(50L)
                .build());
    }

    private Order persistOrder(Member member, Performance performance, TicketDate ticketDate,
                                TicketOrderStatus status) {
        return em.persist(Order.builder()
                .member(member)
                .paymentKey("pk-" + UUID.randomUUID())
                .performance(performance)
                .ticketDate(ticketDate)
                .ticketOrderStatus(status)
                .build());
    }

    /** create_date는 @CreatedDate(updatable=false)라 JPA dirty checking으로는 못 바꾸므로 네이티브 쿼리로 직접 백데이트한다. */
    private void backdateCreateDate(Long orderId, LocalDateTime createDate) {
        jdbcTemplate.update("UPDATE orders SET create_date = ? WHERE order_id = ?", createDate, orderId);
    }
}

package com.yeogong.demo.ticket.repository;

import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.dto.TicketDateRow;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * performance_id 컬럼 없이 시즌을 거치는 공연 단위 조회·벌크 변경이 여러 시즌을 모두 포함하고 다른 공연은
 * 건드리지 않는지 실제 Postgres로 확인한다.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvancePerformanceRepository.class, BlockRepositoryAdvance.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
class TicketTablesSeasonPathRepositoryTest {

    @Autowired private TestEntityManager em;
    @Autowired private TicketDateRepository ticketDateRepository;
    @Autowired private TicketInfoRepository ticketInfoRepository;
    @Autowired private DiscountRepository discountRepository;
    @Autowired private AdvancePerformanceRepository performanceRepository;

    private final LocalDateTime base = LocalDateTime.now().plusDays(5).withNano(0);
    private Performance target;
    private Performance other;
    private TicketDate season1Date;
    private TicketDate season2Date;
    private TicketDate otherDate;
    private Discount season1Discount;

    @BeforeEach
    void setUp() {
        target = performance("대상 공연");
        other = performance("다른 공연");
        PerformanceSeason season1 = SeasonFixture.persistFirst(em.getEntityManager(), target);
        PerformanceSeason season2 = season(target, 2);
        PerformanceSeason otherSeason = SeasonFixture.persistFirst(em.getEntityManager(), other);
        season1Date = tickets(season1, base);
        season2Date = tickets(season2, base.plusDays(10));
        otherDate = tickets(otherSeason, base.plusDays(20));
        season1Discount = discountRepository.findBySeason_PerformanceIdAndDeletedFalse(target.getId()).stream()
                .filter(d -> d.getSeason().getId().equals(season1.getId())).findFirst().orElseThrow();
        em.flush();
        em.clear();
    }

    @Test
    @DisplayName("공연 단위 조회 — 공연의 모든 시즌을 포함하고 다른 공연은 뺀다")
    void findByPerformance_coversAllSeasonsOnly() {
        assertThat(ticketDateRepository.findBySeason_PerformanceIdAndDeletedFalseOrderByEnableDateDesc(target.getId()))
                .extracting(TicketDate::getId).containsExactly(season2Date.getId(), season1Date.getId());
        assertThat(ticketInfoRepository.findBySeason_PerformanceIdAndDeletedFalse(target.getId())).hasSize(2);
        assertThat(discountRepository.countBySeason_PerformanceIdAndDeletedFalse(target.getId())).isEqualTo(2);
        assertThat(ticketDateRepository.findMaxUpcomingEnableDate(target.getId(), LocalDateTime.now()))
                .contains(base.plusDays(10));
    }

    @Test
    @DisplayName("회차 소속 확인 — 다른 공연 id로는 찾을 수 없다")
    void findByIdAndPerformance_rejectsOtherPerformance() {
        assertThat(ticketDateRepository.findByIdAndSeason_PerformanceId(season2Date.getId(), target.getId())).isPresent();
        assertThat(ticketDateRepository.findByIdAndSeason_PerformanceId(season2Date.getId(), other.getId())).isEmpty();
    }

    @Test
    @DisplayName("공연 삭제 — 시즌이 먼저 삭제 표시돼도 회차·티켓 종류·할인이 모두 삭제 표시되고 다른 공연은 그대로다")
    void softDelete_worksAfterSeasonsAreSoftDeleted() {
        em.getEntityManager().createNativeQuery("UPDATE performance_season SET deleted = true WHERE performance_id = ?1")
                .setParameter(1, target.getId()).executeUpdate();

        ticketDateRepository.softDeleteAllByPerformanceId(target.getId());
        ticketInfoRepository.softDeleteAllByPerformanceId(target.getId());
        discountRepository.softDeleteAllByPerformanceId(target.getId());
        em.clear();

        assertThat(ticketDateRepository.findBySeason_PerformanceId(target.getId()))
                .hasSize(2).allMatch(TicketDate::isDeleted);
        assertThat(ticketInfoRepository.findBySeason_PerformanceId(target.getId()))
                .hasSize(2).allMatch(TicketInfo::isDeleted);
        assertThat(discountRepository.findBySeason_PerformanceIdAndDeletedFalse(target.getId())).isEmpty();
        assertThat(ticketDateRepository.findBySeason_PerformanceIdAndDeletedFalseOrderByEnableDateDesc(other.getId()))
                .extracting(TicketDate::getId).containsExactly(otherDate.getId());
        assertThat(ticketInfoRepository.findBySeason_PerformanceIdAndDeletedFalse(other.getId())).hasSize(1);
        assertThat(discountRepository.countBySeason_PerformanceIdAndDeletedFalse(other.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("할인 단건 조회 — 트랜잭션 밖 소속 확인을 위해 시즌이 함께 로딩된다")
    void discountFindById_fetchesSeason() {
        Discount found = discountRepository.findById(season1Discount.getId()).orElseThrow();

        assertThat(Hibernate.isInitialized(found.getSeason())).isTrue();
    }

    @Test
    @DisplayName("상세 회차 — 여러 시즌의 회차를 모두 내림차순으로 돌려주고, 회차 없는 시즌의 null 행은 뺀다")
    void detailLiveRows_multipleSeasonsWithEmptySeason() {
        season(em.find(Performance.class, target.getId()), 3);
        em.flush();
        em.clear();

        assertThat(performanceRepository.findVisibleDetailLiveRows(target.getId(), null).orElseThrow().ticketDates())
                .extracting(TicketDateRow::id).containsExactly(season2Date.getId(), season1Date.getId());
    }

    private Performance performance(String title) {
        return em.persist(Performance.builder().title(title).venue_name("테스트 극장").area("서울특별시")
                .start_date(base).end_date(base.plusDays(30)).isOpenRun(false).build());
    }

    private PerformanceSeason season(Performance performance, int seasonNo) {
        return em.persist(PerformanceSeason.builder().performance(performance).seasonNo(seasonNo)
                .startDate(base).endDate(base.plusDays(30)).amount(10L).build());
    }

    private TicketDate tickets(PerformanceSeason season, LocalDateTime enableDate) {
        em.persist(TicketInfo.builder().season(season).ticketType(TicketType.NORMAL).price(10_000L).build());
        em.persist(Discount.builder().season(season).discountName("조기 예매")
                .discountType(DiscountType.PERCENT).discountValue("10").build());
        return em.persist(TicketDate.builder().season(season).enableDate(enableDate).amountLeft(10L).build());
    }
}

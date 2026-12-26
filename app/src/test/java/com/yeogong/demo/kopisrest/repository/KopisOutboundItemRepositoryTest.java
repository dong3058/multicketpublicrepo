package com.yeogong.demo.kopisrest.repository;

import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link KopisOutboundItemRepository#existsStagedSummary} 실제 쿼리 검증 — 집계 행의 sortKey(회차 id)를 회차의
 * 공연으로 이어 파티션 범위를 판정하는 조인이 의도대로 동작하는지가 핵심이라 실 Postgres로 검증한다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("KopisOutboundItemRepository.existsStagedSummary — 파티션 범위 집계 스테이징 여부")
class KopisOutboundItemRepositoryTest {

    private static final LocalDate TARGET = LocalDate.of(2026, 10, 1);

    @Autowired private TestEntityManager em;
    @Autowired private KopisOutboundItemRepository repository;

    private Performance performance;
    private TicketDate ticketDate;

    @BeforeEach
    void setUp() {
        performance = em.persist(Performance.builder()
                .title("테스트 공연").venue_name("테스트 공연장").area("서울특별시")
                .ticketOpenDate(LocalDateTime.of(2026, 9, 1, 10, 0))
                .build());
        ticketDate = em.persist(TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), performance)).enableDate(LocalDateTime.of(2026, 10, 8, 19, 0)).amountLeft(10L).build());
    }

    @Test
    @DisplayName("파티션 범위의 공연 회차로 스테이징된 집계가 있으면 true, 범위 밖이면 false")
    void existsStagedSummary_matchesByPerformanceRange() {
        persistItem(KopisOutboundGubun.DAILY_SUM, TARGET, ticketDate.getId());
        em.flush();

        Long id = performance.getId();
        assertThat(repository.existsStagedSummary(KopisOutboundGubun.DAILY_SUM, TARGET, id, id)).isTrue();
        assertThat(repository.existsStagedSummary(KopisOutboundGubun.DAILY_SUM, TARGET, id + 1, id + 100)).isFalse();
    }

    @Test
    @DisplayName("다른 날짜·다른 종류의 행과 0건 더미 행(sortKey=0)은 스테이징으로 보지 않는다")
    void existsStagedSummary_ignoresOtherDateGubunAndDummy() {
        persistItem(KopisOutboundGubun.DAILY_SUM, TARGET.plusDays(1), ticketDate.getId());
        persistItem(KopisOutboundGubun.MONTHLY_SUM, TARGET, ticketDate.getId());
        persistItem(KopisOutboundGubun.DAILY_SUM, TARGET, 0L);
        em.flush();

        Long id = performance.getId();
        assertThat(repository.existsStagedSummary(KopisOutboundGubun.DAILY_SUM, TARGET, id, id)).isFalse();
    }

    private void persistItem(KopisOutboundGubun gubun, LocalDate targetDate, Long sortKey) {
        em.persist(KopisOutboundItem.builder()
                .gubun(gubun).targetDate(targetDate).sortKey(sortKey).payload("{}").build());
    }
}

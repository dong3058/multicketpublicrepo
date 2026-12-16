package com.yeogong.demo.settlement.repository;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementMemo;
import com.yeogong.demo.settlement.dto.SettlementItemDto;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SettlementAdvanceRepository#getSettlementForRound} — 회차 일시가 아니라 회차 id로 정산 1건을 찾는지 실제
 * Postgres에서 본다. 같은 공연에 같은 일시 회차가 둘이면 일시로는 구분할 수 없다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, SettlementAdvanceRepository.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("SettlementAdvanceRepository#getSettlementForRound — 회차 id 기준 정산 조회")
class SettlementAdvanceRepositoryRoundTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private SettlementAdvanceRepository settlementAdvanceRepository;

    private Member creator;
    private Performance performance;
    private Performance otherPerformance;

    @BeforeEach
    void setUp() {
        creator = em.persist(Member.builder()
                .email("creator-" + UUID.randomUUID() + "@test.com")
                .nickName("창작자")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
        performance = persistPerformance("공연A");
        otherPerformance = persistPerformance("공연B");
    }

    @Test
    @DisplayName("같은 공연·같은 일시의 정산이 둘이어도 넘긴 회차 id의 정산을 돌려준다")
    void sameEnableDate_returnsSettlementOfGivenTicketDate() {
        LocalDateTime roundAt = LocalDateTime.now().minusDays(3).truncatedTo(ChronoUnit.MICROS);
        Settlement first = persistSettlement(performance, 601L, roundAt, 10_000L);
        Settlement second = persistSettlement(performance, 602L, roundAt, 30_000L);
        em.flush();
        em.clear();

        SettlementItemDto resultFirst = settlementAdvanceRepository.getSettlementForRound(performance.getId(), 601L);
        SettlementItemDto resultSecond = settlementAdvanceRepository.getSettlementForRound(performance.getId(), 602L);

        assertThat(resultFirst).isNotNull();
        assertThat(resultSecond).isNotNull();
        assertThat(resultFirst).usingRecursiveComparison()
                .isEqualTo(SettlementItemDto.from(em.find(Settlement.class, first.getId())));
        assertThat(resultSecond).usingRecursiveComparison()
                .isEqualTo(SettlementItemDto.from(em.find(Settlement.class, second.getId())));
        assertThat(resultFirst).usingRecursiveComparison().isNotEqualTo(resultSecond);
    }

    @Test
    @DisplayName("그 회차 id의 정산이 없으면 null을 돌려준다")
    void noSettlementForTicketDate_returnsNull() {
        persistSettlement(performance, 701L, LocalDateTime.now().minusDays(3), 10_000L);
        em.flush();
        em.clear();

        assertThat(settlementAdvanceRepository.getSettlementForRound(performance.getId(), 702L)).isNull();
    }

    @Test
    @DisplayName("회차 id가 같아도 다른 공연의 정산은 돌려주지 않는다")
    void sameTicketDateIdOtherPerformance_returnsNull() {
        persistSettlement(otherPerformance, 801L, LocalDateTime.now().minusDays(3), 10_000L);
        em.flush();
        em.clear();

        assertThat(settlementAdvanceRepository.getSettlementForRound(performance.getId(), 801L)).isNull();
    }

    private Settlement persistSettlement(Performance perf, Long ticketDateId, LocalDateTime enableDate, Long amount) {
        return em.persist(new Settlement(perf, ticketDateId, enableDate, creator, amount, LocalDate.of(2026, 3, 10),
                new SettlementMemo(amount, 0L, new BigDecimal("6.5"), amount)));
    }

    private Performance persistPerformance(String title) {
        Performance perf = Performance.builder()
                .kopisId("KOPIS-" + UUID.randomUUID())
                .title(title)
                .venue_name("테스트 공연장")
                .posterUrl("https://example.com/poster.jpg")
                .area("서울특별시")
                .member(creator)
                .isOpenRun(false)
                .build();
        perf.updateTicketAmount(100L);
        return em.persist(perf);
    }
}

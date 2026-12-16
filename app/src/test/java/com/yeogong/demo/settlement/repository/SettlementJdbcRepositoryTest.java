package com.yeogong.demo.settlement.repository;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.SettlementBulkInsertRow;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SettlementJdbcRepository#bulkInsert} 실제 다중 VALUES INSERT ... RETURNING id 검증.
 *
 * <p>{@code JdbcTemplateTestConfig}로 DataSource 기반 JdbcTemplate을 직접 등록한다 —
 * {@code @DataJpaTest}가 JdbcTemplate 자동 설정까지 포함하는지 보장되지 않으므로,
 * {@code @ConditionalOnMissingBean}으로 이미 있으면 그걸 쓰고 없으면 이 테스트가 채운다.</p>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, SettlementJdbcRepository.class,
        SettlementJdbcRepositoryTest.JdbcTemplateTestConfig.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("SettlementJdbcRepository — 벌크 INSERT ... RETURNING id 검증")
class SettlementJdbcRepositoryTest {

    @TestConfiguration
    static class JdbcTemplateTestConfig {
        @Bean
        @ConditionalOnMissingBean(JdbcTemplate.class)
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }
    }

    @Autowired
    private TestEntityManager em;

    @Autowired
    private SettlementJdbcRepository settlementJdbcRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Performance performanceA;
    private Performance performanceB;
    private Member creator;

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

        performanceA = persistPerformance("공연A");
        performanceB = persistPerformance("공연B");

        em.flush();
        em.clear();
    }

    @Test
    @DisplayName("여러 행을 한 번의 INSERT로 적재하고, 생성된 id 개수만큼 반환한다")
    void bulkInsert_returnsGeneratedIdsForAllRows() {
        LocalDateTime enableDate1 = LocalDateTime.now().minusDays(3);
        LocalDateTime enableDate2 = LocalDateTime.now().minusDays(2);

        List<SettlementBulkInsertRow> rows = List.of(
                new SettlementBulkInsertRow(performanceA.getId(), 1L, enableDate1, creator.getId(),
                        18_000L, LocalDate.of(2026, 3, 10), 20_000L, 5_000L, BigDecimal.TEN, 18_000L),
                new SettlementBulkInsertRow(performanceB.getId(), 2L, enableDate2, creator.getId(),
                        9_000L, LocalDate.of(2026, 3, 10), 10_000L, 0L, BigDecimal.TEN, 9_000L)
        );

        List<Long> ids = settlementJdbcRepository.bulkInsert(rows);

        assertThat(ids).hasSize(2);
        assertThat(ids).doesNotContainNull();

        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM settlement WHERE id IN (?, ?)", Long.class, ids.get(0), ids.get(1));
        assertThat(count).isEqualTo(2L);
    }

    @Test
    @DisplayName("삽입된 행의 컬럼 값이 요청한 값과 정확히 일치한다")
    void bulkInsert_persistsExactColumnValues() {
        LocalDateTime enableDate = LocalDateTime.now().minusDays(1);
        SettlementBulkInsertRow row = new SettlementBulkInsertRow(
                performanceA.getId(), 1L, enableDate, creator.getId(),
                18_000L, LocalDate.of(2026, 3, 10), 20_000L, 5_000L, BigDecimal.TEN, 18_000L);

        Long id = settlementJdbcRepository.bulkInsert(List.of(row)).get(0);

        Settlement saved = em.find(Settlement.class, id);
        assertThat(saved.getPerformance().getId()).isEqualTo(performanceA.getId());
        assertThat(saved.getEnableDate()).isEqualToIgnoringNanos(enableDate);
        assertThat(saved.getCreator().getId()).isEqualTo(creator.getId());
        assertThat(saved.getSettlementAmount()).isEqualTo(18_000L);
        assertThat(saved.getSettlementDate()).isEqualTo(LocalDate.of(2026, 3, 10));
        assertThat(saved.getTransferId()).isNull();
        assertThat(saved.getStatus()).isEqualTo(SettlementStatus.PENDING);
    }

    @Test
    @DisplayName("create_date/update_date는 JPA 라이프사이클 콜백 없이도 직접 채워진다")
    void bulkInsert_populatesAuditColumnsWithoutJpaLifecycle() {
        SettlementBulkInsertRow row = new SettlementBulkInsertRow(
                performanceA.getId(), 1L, LocalDateTime.now().minusDays(1), creator.getId(),
                10_000L, LocalDate.of(2026, 3, 10), 10_000L, 0L, BigDecimal.ZERO, 10_000L);

        Long id = settlementJdbcRepository.bulkInsert(List.of(row)).get(0);

        Settlement saved = em.find(Settlement.class, id);
        assertThat(saved.getCreateDate()).isNotNull();
        assertThat(saved.getUpdateDate()).isNotNull();
    }

    @Test
    @DisplayName("회차 id(ticket_date_id)가 행마다 그대로 저장된다")
    void bulkInsert_persistsTicketDateIdPerRow() {
        LocalDateTime enableDate = LocalDateTime.now().minusDays(1);
        List<Long> ids = settlementJdbcRepository.bulkInsert(List.of(
                new SettlementBulkInsertRow(performanceA.getId(), 301L, enableDate, creator.getId(),
                        10_000L, LocalDate.of(2026, 3, 10), 10_000L, 0L, BigDecimal.ZERO, 10_000L),
                new SettlementBulkInsertRow(performanceB.getId(), 302L, enableDate, creator.getId(),
                        20_000L, LocalDate.of(2026, 3, 10), 20_000L, 0L, BigDecimal.ZERO, 20_000L)));

        assertThat(em.find(Settlement.class, ids.get(0)).getTicketDateId()).isEqualTo(301L);
        assertThat(em.find(Settlement.class, ids.get(1)).getTicketDateId()).isEqualTo(302L);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT ticket_date_id FROM settlement WHERE id = ?", Long.class, ids.get(1))).isEqualTo(302L);
    }

    @Test
    @DisplayName("같은 공연·같은 일시라도 회차 id가 다르면 정산 row 두 개가 함께 들어간다")
    void bulkInsert_sameEnableDateDifferentTicketDate_bothInserted() {
        LocalDateTime enableDate = LocalDateTime.now().minusDays(1);
        List<Long> ids = settlementJdbcRepository.bulkInsert(List.of(
                new SettlementBulkInsertRow(performanceA.getId(), 401L, enableDate, creator.getId(),
                        10_000L, LocalDate.of(2026, 3, 10), 10_000L, 0L, BigDecimal.ZERO, 10_000L),
                new SettlementBulkInsertRow(performanceA.getId(), 402L, enableDate, creator.getId(),
                        20_000L, LocalDate.of(2026, 3, 10), 20_000L, 0L, BigDecimal.ZERO, 20_000L)));

        assertThat(ids).hasSize(2).doesNotContainNull();
    }

    @Test
    @DisplayName("같은 공연·같은 회차 id로 두 번 넣으면 uq_settlement_performance_ticket_date 유니크 위반이 난다")
    void bulkInsert_samePerformanceAndTicketDateTwice_violatesUniqueConstraint() {
        settlementJdbcRepository.bulkInsert(List.of(new SettlementBulkInsertRow(
                performanceA.getId(), 501L, LocalDateTime.now().minusDays(2), creator.getId(),
                10_000L, LocalDate.of(2026, 3, 10), 10_000L, 0L, BigDecimal.ZERO, 10_000L)));

        SettlementBulkInsertRow duplicate = new SettlementBulkInsertRow(
                performanceA.getId(), 501L, LocalDateTime.now().minusDays(1), creator.getId(),
                5_000L, LocalDate.of(2026, 3, 10), 5_000L, 0L, BigDecimal.ZERO, 5_000L);

        assertThatThrownBy(() -> settlementJdbcRepository.bulkInsert(List.of(duplicate)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_settlement_performance_ticket_date");
    }

    @Test
    @DisplayName("빈 리스트를 넘기면 SQL을 실행하지 않고 빈 리스트를 반환한다")
    void bulkInsert_emptyList_returnsEmptyWithoutQuery() {
        List<Long> ids = settlementJdbcRepository.bulkInsert(List.of());

        assertThat(ids).isEmpty();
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

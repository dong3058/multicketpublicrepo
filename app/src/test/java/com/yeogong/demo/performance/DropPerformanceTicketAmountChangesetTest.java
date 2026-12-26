package com.yeogong.demo.performance;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 129 changeset(performance.ticket_amount 제거)을 실제 Postgres에서 Liquibase로 적용하고 되돌려 본다.
 *
 * <p>test 프로파일은 Liquibase를 끄고 Hibernate가 스키마를 만들므로, 임시 스키마에 이 changeset이 건드리는 두 테이블만
 * 만들어 적용한다. changelog 전체를 처음부터 적용하는 검증은 아니다.</p>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("129-drop-performance-ticket-amount — 적용과 롤백")
class DropPerformanceTicketAmountChangesetTest {

    private static final String CHANGELOG = "db/changelog/changes/129-drop-performance-ticket-amount.sql";

    @Value("${spring.datasource.url}") private String url;
    @Value("${spring.datasource.username}") private String username;
    @Value("${spring.datasource.password}") private String password;

    private final String schema = "changeset_129_" + UUID.randomUUID().toString().replace("-", "");
    private DriverManagerDataSource schemaDataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void createSchema() {
        schemaDataSource = new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, username, password);
        jdbc = new JdbcTemplate(schemaDataSource);
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("CREATE TABLE performance (id BIGINT PRIMARY KEY, current_season_id BIGINT, ticket_amount BIGINT)");
        jdbc.execute("""
                CREATE TABLE performance_season (
                    id BIGINT PRIMARY KEY, performance_id BIGINT NOT NULL, season_no INTEGER NOT NULL,
                    end_date TIMESTAMP, amount BIGINT, deleted BOOLEAN NOT NULL)""");
    }

    @AfterEach
    void dropSchema() {
        jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
    }

    @Test
    @DisplayName("적용하면 ticket_amount 컬럼만 사라지고 공연 행은 남는다")
    void update_dropsColumnAndKeepsRows() throws Exception {
        performance(1L, 11L, 100L);

        update();

        assertThat(ticketAmountColumnCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT current_season_id FROM performance WHERE id = 1", Long.class))
                .isEqualTo(11L);
    }

    @Test
    @DisplayName("되돌리면 컬럼이 다시 생기고 활성 시즌 규칙대로 좌석 수가 채워진다")
    void rollback_recreatesColumnAndBackfillsCurrentSeasonAmount() throws Exception {
        LocalDateTime past = LocalDateTime.now().minusDays(10);
        LocalDateTime future = LocalDateTime.now().plusDays(10);

        // 1: 끝난 시즌 뒤에 진행·예정 시즌 — 안 끝난 가장 앞 시즌. 저장된 current_season_id(끝난 시즌)는 따르지 않는다.
        performance(1L, 11L, 10L);
        season(11L, 1L, 1, past, 10L, false);
        season(12L, 1L, 2, future, 20L, false);
        season(13L, 1L, 3, future.plusDays(30), 30L, false);
        // 2: 모두 끝남 — 가장 최근 시즌
        performance(2L, 21L, 40L);
        season(21L, 2L, 1, past.minusDays(30), 40L, false);
        season(22L, 2L, 2, past, 50L, false);
        // 3: 시즌까지 삭제된 공연 — 저장된 current_season_id
        performance(3L, 31L, 60L);
        season(31L, 3L, 1, future, 60L, true);
        season(32L, 3L, 2, future.plusDays(30), 70L, true);
        // 4: 시즌 없는 공연(KOPIS 등) — null
        performance(4L, null, null);
        // 5: 종료일 없는 시즌은 끝나지 않은 것으로 보고, 삭제된 앞 시즌은 건너뛴다
        performance(5L, 52L, 90L);
        season(51L, 5L, 1, future, 80L, true);
        season(52L, 5L, 2, null, 90L, false);

        update();
        rollback();

        assertThat(ticketAmountColumnCount()).isEqualTo(1);
        assertThat(ticketAmount(1L)).isEqualTo(20L);
        assertThat(ticketAmount(2L)).isEqualTo(50L);
        assertThat(ticketAmount(3L)).isEqualTo(60L);
        assertThat(ticketAmount(4L)).isNull();
        assertThat(ticketAmount(5L)).isEqualTo(90L);
    }

    // ── 헬퍼 ─────────────────────────────────────────────────────────────

    private void update() throws Exception {
        try (Connection connection = schemaDataSource.getConnection()) {
            liquibase(connection).update("");
        }
    }

    private void rollback() throws Exception {
        try (Connection connection = schemaDataSource.getConnection()) {
            liquibase(connection).rollback(1, "");
        }
    }

    private Liquibase liquibase(Connection connection) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(connection));
        return new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database);
    }

    private void performance(Long id, Long currentSeasonId, Long ticketAmount) {
        jdbc.update("INSERT INTO performance (id, current_season_id, ticket_amount) VALUES (?, ?, ?)",
                id, currentSeasonId, ticketAmount);
    }

    private void season(Long id, Long performanceId, int seasonNo, LocalDateTime endDate, Long amount, boolean deleted) {
        jdbc.update("INSERT INTO performance_season (id, performance_id, season_no, end_date, amount, deleted) "
                + "VALUES (?, ?, ?, ?, ?, ?)", id, performanceId, seasonNo, endDate, amount, deleted);
    }

    private int ticketAmountColumnCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns "
                + "WHERE table_schema = ? AND table_name = 'performance' AND column_name = 'ticket_amount'",
                Integer.class, schema);
    }

    private Long ticketAmount(Long performanceId) {
        return jdbc.queryForObject("SELECT ticket_amount FROM performance WHERE id = ?", Long.class, performanceId);
    }
}

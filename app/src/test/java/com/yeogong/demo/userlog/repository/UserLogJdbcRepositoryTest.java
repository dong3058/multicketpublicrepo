package com.yeogong.demo.userlog.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.MetaData;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.RefType;
import com.yeogong.demo.userlog.metadata.search.SearchMetaData;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.performance.dto.Region;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * {@link UserLogJdbcRepository#bulkInsert} 실제 배치 INSERT를 real Postgres로 검증한다.
 *
 * <p>{@code user_log.genres}/{@code meta_data}는 Postgres native {@code json} 컬럼이라,
 * {@code ps.setString()}으로 그냥 바인딩하면 파라미터가 {@code character varying}으로 전송되어
 * "column ... is of type json but expression is of type character varying"로 INSERT 자체가
 * 거부된다 — {@code RabbitMqManager.logSetting()}이 실제 운영에서 이 에러로 DLQ에 빠졌던 회귀를
 * 여기서 잡는다. {@link com.yeogong.demo.userlog.UserLogJsonPersistenceTest}는 JPA(em.persist)
 * 경로만 검증하므로, raw JDBC 배치 경로는 이 테스트가 커버한다.</p>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, UserLogJdbcRepository.class,
        UserLogJdbcRepositoryTest.TestBeansConfig.class})
@DisplayName("UserLogJdbcRepository — user_log 배치 INSERT의 json 컬럼 바인딩 검증")
class UserLogJdbcRepositoryTest {

    @TestConfiguration
    static class TestBeansConfig {
        @Bean
        @ConditionalOnMissingBean(JdbcTemplate.class)
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        @ConditionalOnMissingBean(ObjectMapper.class)
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }

    @Autowired private TestEntityManager em;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserLogJdbcRepository userLogJdbcRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Nested
    @DisplayName("write — genres/metaData가 채워진 로그 저장")
    class Write {

        @Test
        @DisplayName("genres·metaData를 채운 UserLog를 배치 INSERT해도 예외 없이 저장되고, 두 컬럼 모두 유효한 JSON으로 들어간다")
        void bulkInsert_withGenresAndMetaData_insertsValidJson() {
            UserLog log = buildLog(101L, List.of("뮤지컬", "연극"), SearchMetaData.of("레미제라블", 12));

            assertThatCode(() -> userLogJdbcRepository.bulkInsert(List.of(log)))
                    .doesNotThrowAnyException();

            String rawGenres = jdbcTemplate.queryForObject(
                    "SELECT genres FROM user_log WHERE ref_type = ? AND ref_id = ?",
                    String.class, RefType.PERFORMANCE.name(), 101L);
            String rawMetaData = jdbcTemplate.queryForObject(
                    "SELECT meta_data FROM user_log WHERE ref_type = ? AND ref_id = ?",
                    String.class, RefType.PERFORMANCE.name(), 101L);

            assertThat(rawGenres).isNotNull();
            assertThat(rawMetaData).isNotNull();
            assertThatCode(() -> objectMapper.readTree(rawGenres)).doesNotThrowAnyException();
            assertThatCode(() -> objectMapper.readTree(rawMetaData)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("genres·metaData가 둘 다 null이어도 예외 없이 저장된다 (익명 사용자 로그)")
        void bulkInsert_withNullGenresAndMetaData_doesNotThrow() {
            UserLog log = buildLog(102L, null, null);

            assertThatCode(() -> userLogJdbcRepository.bulkInsert(List.of(log)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("빈 리스트를 넘기면 아무 쿼리도 실행하지 않는다")
        void bulkInsert_emptyList_doesNothing() {
            assertThatCode(() -> userLogJdbcRepository.bulkInsert(List.of()))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("read — 저장한 값의 데이터 정합성")
    class Read {

        @Test
        @DisplayName("raw JDBC로 저장한 로그를 JPA(em.find류 조회)로 다시 읽으면 genres·metaData가 저장한 값과 동일하다")
        void find_afterJdbcInsert_returnsOriginalValues() {
            UserLog log = buildLog(201L, List.of("뮤지컬", "연극", "아동가족극"), SearchMetaData.of("레미제라블", 12));
            userLogJdbcRepository.bulkInsert(List.of(log));
            em.clear();

            UserLog found = em.getEntityManager()
                    .createQuery("select u from UserLog u where u.refType = :refType and u.refId = :refId", UserLog.class)
                    .setParameter("refType", RefType.PERFORMANCE)
                    .setParameter("refId", 201L)
                    .getSingleResult();

            assertThat(found.getGenres()).containsExactly("뮤지컬", "연극", "아동가족극");
            assertThat(found.getMetaData()).isInstanceOf(SearchMetaData.class);
            SearchMetaData meta = (SearchMetaData) found.getMetaData();
            assertThat(meta.getKeyword()).isEqualTo("레미제라블");
            assertThat(meta.getResultCount()).isEqualTo(12);
            assertThat(found.getAge()).isEqualTo(28L);
            assertThat(found.getGender()).isEqualTo(Gender.MALE);
            assertThat(found.getRegion()).isEqualTo(Region.SEOUL);
            assertThat(found.getActionType()).isEqualTo(ActionType.PERFORMANCE_VIEW);
        }
    }

    // ── helpers ──────────────────────────────────────────────────────

    private UserLog buildLog(Long refId, List<String> genres, MetaData metaData) {
        UserLog log = UserLog.builder()
                .refType(RefType.PERFORMANCE)
                .refId(refId)
                .actAt(LocalDateTime.now())
                .actionType(ActionType.PERFORMANCE_VIEW)
                .build();
        ReflectionTestUtils.setField(log, "age", 28L);
        ReflectionTestUtils.setField(log, "gender", Gender.MALE);
        ReflectionTestUtils.setField(log, "region", Region.SEOUL);
        ReflectionTestUtils.setField(log, "genres", genres);
        ReflectionTestUtils.setField(log, "metaData", metaData);
        return log;
    }
}

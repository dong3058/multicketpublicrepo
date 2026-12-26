package com.yeogong.demo.userlog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.RefType;
import com.yeogong.demo.userlog.metadata.search.SearchMetaData;
import com.yeogong.demo.config.infra.JpaConfig;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * {@code UserLog.genres}/{@code UserLog.metaData}(둘 다 Postgres {@code json} 컬럼 + 컨버터 +
 * {@code @JdbcTypeCode(SqlTypes.JSON)})의 실제 read/write를 real Postgres로 검증한다.
 * {@link com.yeogong.demo.payment.entity.OrderMemberSnapshotJsonPersistenceTest}와 같은 회귀
 * (json 컬럼에 varchar 바인딩 → INSERT 타입 불일치 에러)를 UserLog 쪽에서도 잡는다.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@DisplayName("UserLog.genres / metaData JSON 컬럼 read/write 검증")
class UserLogJsonPersistenceTest {

    @Autowired TestEntityManager em;
    @Autowired JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Nested
    @DisplayName("write — genres/metaData 저장")
    class Write {

        @Test
        @DisplayName("genres·metaData를 채워 저장해도 예외 없이 INSERT되고, 두 컬럼 모두 유효한 JSON으로 저장된다")
        void save_withGenresAndMetaData_insertsValidJson() {
            UserLog log = buildLog(List.of("뮤지컬", "연극"), SearchMetaData.of("레미제라블", 12));

            assertThatCode(() -> {
                em.persist(log);
                em.flush();
            }).doesNotThrowAnyException();

            String rawGenres = jdbcTemplate.queryForObject(
                    "SELECT genres FROM user_log WHERE id = ?", String.class, log.getId());
            String rawMetaData = jdbcTemplate.queryForObject(
                    "SELECT meta_data FROM user_log WHERE id = ?", String.class, log.getId());

            assertThat(rawGenres).isNotNull();
            assertThat(rawMetaData).isNotNull();
            assertThatCode(() -> objectMapper.readTree(rawGenres)).doesNotThrowAnyException();
            assertThatCode(() -> objectMapper.readTree(rawMetaData)).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("read — genres/metaData 조회")
    class Read {

        @Test
        @DisplayName("저장한 genres·metaData를 em.find()로 다시 읽으면 원래 값과 동일하다 (metaData는 다형 역직렬화까지 확인)")
        void find_returnsOriginalGenresAndMetaData() {
            UserLog log = buildLog(List.of("뮤지컬", "연극"), SearchMetaData.of("레미제라블", 12));
            em.persist(log);
            Long id = log.getId();
            em.flush();
            em.clear();

            UserLog found = em.find(UserLog.class, id);

            assertThat(found.getGenres()).containsExactly("뮤지컬", "연극");
            assertThat(found.getMetaData()).isInstanceOf(SearchMetaData.class);
            SearchMetaData meta = (SearchMetaData) found.getMetaData();
            assertThat(meta.getKeyword()).isEqualTo("레미제라블");
            assertThat(meta.getResultCount()).isEqualTo(12);
        }

        @Test
        @DisplayName("genres·metaData가 둘 다 null이면 예외 없이 저장/조회된다")
        void find_withNullGenresAndMetaData_returnsNull() {
            UserLog log = buildLog(null, null);
            em.persist(log);
            Long id = log.getId();
            em.flush();
            em.clear();

            UserLog found = em.find(UserLog.class, id);

            assertThat(found.getGenres()).isNull();
            assertThat(found.getMetaData()).isNull();
        }
    }

    // ── helpers ──────────────────────────────────────────────────────

    private UserLog buildLog(List<String> genres, MetaData metaData) {
        UserLog log = UserLog.builder()
                .refType(RefType.PERFORMANCE)
                .refId(1L)
                .actAt(LocalDateTime.now())
                .actionType(ActionType.PERFORMANCE_VIEW)
                .build();
        ReflectionTestUtils.setField(log, "genres", genres);
        ReflectionTestUtils.setField(log, "metaData", metaData);
        return log;
    }
}

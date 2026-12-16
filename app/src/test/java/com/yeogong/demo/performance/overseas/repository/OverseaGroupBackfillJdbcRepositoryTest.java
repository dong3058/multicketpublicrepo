package com.yeogong.demo.performance.overseas.repository;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.EventKey;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.EventRef;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.KeySource;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 공연 묶음 백필이 쓰는 JDBC 쿼리를 실제 로컬 Postgres로 확인한다(application-test.yaml, 테스트마다 롤백).
 *
 * <p>테스트 스키마는 Hibernate가 만들어 회차·묶음 id가 둘 다 1부터 시작한다. 운영에서는 100 changelog가 묶음 id를 기존
 * 회차 id보다 크게 시작시키므로, 즐겨찾기 테스트는 같은 조건을 만들려고 묶음 시퀀스를 먼저 회차 id 위로 올린다.</p>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, OverseaGroupBackfillJdbcRepository.class, OverseaPerformanceGroupJdbcRepository.class,
        PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("OverseaGroupBackfillJdbcRepository")
class OverseaGroupBackfillJdbcRepositoryTest {

    @Autowired private TestEntityManager em;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private OverseaGroupBackfillJdbcRepository backfillRepository;
    @Autowired private OverseaPerformanceGroupJdbcRepository groupJdbcRepository;

    private final String prefix = "bf-" + UUID.randomUUID().toString().substring(0, 8);

    /** 묶음 도입 전에 저장된 회차 — 키와 묶음이 없다. */
    private OverseaPerformance legacyEvent(String suffix) {
        OverseaPerformance e = em.persist(OverseaPerformance.builder()
                .ticketmasterId(prefix + "-" + suffix).name("Show").build());
        em.flush();
        jdbcTemplate.update("UPDATE oversea_performance SET group_key = NULL WHERE id = ?", e.getId());
        return e;
    }

    private OverseaPerformance event(String suffix, String attractionId, String venueId, Long groupId) {
        OverseaPerformance e = OverseaPerformance.builder()
                .ticketmasterId(prefix + "-" + suffix).name("Show").attractionId(attractionId).venueId(venueId).build();
        e.assignGroup(groupId);
        return em.persist(e);
    }

    private Member member() {
        return em.persist(Member.builder()
                .email(prefix + "@test.com")
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Favorite favorite(Member member, long refId, boolean deleted) {
        Favorite f = Favorite.builder().member(member).refId(refId).performanceType(PerformanceType.OVERSEA).build();
        if (deleted) f.softDelete();
        return em.persist(f);
    }

    private void moveGroupSequenceAboveEvents() {
        jdbcTemplate.queryForObject("""
                SELECT setval(pg_get_serial_sequence('oversea_performance_group', 'id'),
                              GREATEST((SELECT COALESCE(MAX(id), 0) FROM oversea_performance),
                                       (SELECT COALESCE(MAX(id), 0) FROM oversea_performance_group)) + 1000)
                """, Long.class);
    }

    private Long groupIdOf(OverseaPerformance e) {
        return jdbcTemplate.queryForObject("SELECT group_id FROM oversea_performance WHERE id = ?", Long.class, e.getId());
    }

    private List<Long[]> favoritesOf(Member member) {
        return jdbcTemplate.query(
                "SELECT ref_id, CASE WHEN deleted THEN 1 ELSE 0 END AS d FROM favorite WHERE member_id = ? ORDER BY id",
                (rs, i) -> new Long[]{rs.getLong("ref_id"), rs.getLong("d")}, member.getId());
    }

    @Test
    @DisplayName("키 없는 회차만 id 순으로 읽고, 채운 키로 묶음을 만들어 묶음 없는 회차를 연결한다")
    void fillKeysAndLink() {
        OverseaPerformance legacy = legacyEvent("legacy");
        OverseaPerformance keyed = event("keyed", prefix, "V", null);
        em.flush();

        List<KeySource> sources = backfillRepository.findEventsWithoutKey(0L, 1000);
        assertThat(sources).extracting(KeySource::id).contains(legacy.getId()).doesNotContain(keyed.getId());

        backfillRepository.updateGroupKeys(List.of(new EventKey(legacy.getId(), "E:" + prefix + "-legacy")));
        groupJdbcRepository.insertMissingGroups();
        backfillRepository.linkUnassignedEvents();

        assertThat(groupIdOf(legacy)).isNotNull();
        assertThat(groupIdOf(keyed)).isNotNull().isNotEqualTo(groupIdOf(legacy));
        assertThat(backfillRepository.findEventsWithoutKey(0L, 1000)).extracting(KeySource::id)
                .doesNotContain(legacy.getId());
    }

    @Test
    @DisplayName("옛 즐겨찾기(회차 id)를 묶음 id로 바꾸고, 다시 돌려도 새로 찜한 묶음 id는 건드리지 않는다")
    void migrateLegacyFavorites() {
        Member member = member();
        OverseaPerformance legacy = legacyEvent("legacy");
        favorite(member, legacy.getId(), false);
        em.flush();
        moveGroupSequenceAboveEvents();
        backfillRepository.updateGroupKeys(List.of(new EventKey(legacy.getId(), "E:" + prefix + "-legacy")));
        groupJdbcRepository.insertMissingGroups();
        backfillRepository.linkUnassignedEvents();
        Long groupId = groupIdOf(legacy);
        assertThat(groupId).isNotEqualTo(legacy.getId());

        assertThat(backfillRepository.needsBackfill()).isTrue();
        assertThat(backfillRepository.migrateLegacyFavorites().migrated()).isEqualTo(1);
        assertThat(favoritesOf(member)).singleElement().satisfies(f -> assertThat(f[0]).isEqualTo(groupId));

        // 다시 돌려도 이미 묶음 id라 그대로다.
        assertThat(backfillRepository.migrateLegacyFavorites().migrated()).isZero();
        assertThat(favoritesOf(member)).singleElement().satisfies(f -> assertThat(f[0]).isEqualTo(groupId));
    }

    @Test
    @DisplayName("같은 회원의 찜이 같은 묶음으로 모이면 살아 있는 찜 하나만 남긴다")
    void migrateLegacyFavorites_dedupes() {
        Member member = member();
        // 같은 공연의 두 날짜(같은 키)를 각각 찜했고, 그중 하나는 지운 찜이다.
        OverseaPerformance day1 = legacyEvent("day1");
        OverseaPerformance day2 = legacyEvent("day2");
        favorite(member, day1.getId(), true);
        favorite(member, day2.getId(), false);
        em.flush();
        moveGroupSequenceAboveEvents();
        String key = "A:" + prefix + "|V:V";
        backfillRepository.updateGroupKeys(List.of(new EventKey(day1.getId(), key), new EventKey(day2.getId(), key)));
        groupJdbcRepository.insertMissingGroups();
        backfillRepository.linkUnassignedEvents();
        Long groupId = groupIdOf(day1);

        OverseaGroupBackfillJdbcRepository.FavoriteMigration result = backfillRepository.migrateLegacyFavorites();

        assertThat(result.deletedDuplicates()).isEqualTo(1);
        assertThat(favoritesOf(member)).singleElement().satisfies(f -> {
            assertThat(f[0]).isEqualTo(groupId);
            assertThat(f[1]).isZero();
        });
    }

    @Test
    @DisplayName("EVENT 묶음에 속하고 아직 확인 안 한 회차만 상세 API 백필 대상이다")
    void eventKeyTargets() {
        OverseaPerformanceGroup eventGroup = em.persist(OverseaPerformanceGroup.create("E:" + prefix + "-legacy"));
        OverseaPerformanceGroup realGroup = em.persist(OverseaPerformanceGroup.create("A:" + prefix + "|V:V"));
        OverseaPerformance target = event("legacy", null, null, eventGroup.getId());
        OverseaPerformance checked = event("checked", null, null, eventGroup.getId());
        OverseaPerformance grouped = event("grouped", prefix, "V", realGroup.getId());
        em.flush();
        backfillRepository.markKeyChecked(List.of(checked.getId()), LocalDateTime.now());

        assertThat(backfillRepository.findEventKeyTargets(0L, 1000)).extracting(EventRef::id)
                .contains(target.getId())
                .doesNotContain(checked.getId(), grouped.getId());
    }
}

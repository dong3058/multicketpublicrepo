package com.yeogong.demo.performance.overseas.repository;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.overseas.domain.OverseaGroupKeyType;
import com.yeogong.demo.performance.overseas.domain.OverseaGroupSnapshot;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository.GroupCard;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository.IdPair;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 묶음 생성·재계산 저장(JDBC batch)과 정리 단계가 쓰는 쿼리를 실제 로컬 Postgres로 확인한다
 * (application-test.yaml, 테스트마다 롤백).
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, OverseaPerformanceGroupJdbcRepository.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("해외 공연 묶음 저장·조회")
class OverseaGroupQueryTest {

    @Autowired private TestEntityManager em;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private OverseaPerformanceRepository performanceRepository;
    @Autowired private OverseaPerformanceGroupRepository groupRepository;
    @Autowired private OverseaPerformanceGroupJdbcRepository groupJdbcRepository;

    private final String prefix = "q-" + UUID.randomUUID().toString().substring(0, 8);

    private OverseaPerformance event(String suffix, String attractionId, String venueId, Long groupId) {
        OverseaPerformance e = OverseaPerformance.builder()
                .ticketmasterId(prefix + "-" + suffix).name("Show").attractionId(attractionId).venueId(venueId).build();
        e.assignGroup(groupId);
        return em.persist(e);
    }

    private OverseaPerformanceGroup group(String key) {
        return em.persist(OverseaPerformanceGroup.create(key));
    }

    private OverseaPerformanceGroup reload(Long id) {
        em.clear();
        return em.find(OverseaPerformanceGroup.class, id);
    }

    @Test
    @DisplayName("묶음이 없는 키만 키 종류와 함께 한 번에 만든다")
    void insertMissingGroups() {
        group("A:" + prefix + "|V:V");
        event("1", prefix, "V", null);
        event("2", null, "V", null);
        event("3", null, null, null);
        em.flush();

        groupJdbcRepository.insertMissingGroups();
        em.clear();

        assertThat(jdbcTemplate.queryForList(
                "SELECT key_type FROM oversea_performance_group WHERE group_key IN (?, ?, ?) ORDER BY key_type",
                String.class, "A:" + prefix + "|V:V", "N:show|V:V", "E:" + prefix + "-3"))
                .containsExactly(OverseaGroupKeyType.ATTRACTION_VENUE.name(), OverseaGroupKeyType.EVENT.name(),
                        OverseaGroupKeyType.NAME_VENUE.name());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oversea_performance_group WHERE group_key = ?", Integer.class,
                "A:" + prefix + "|V:V")).isEqualTo(1);
    }

    @Test
    @DisplayName("카드 값·회차 연결·옛 묶음 표시를 일괄 저장한다")
    void batchWrites() {
        OverseaPerformanceGroup target = group("A:" + prefix + "|V:V");
        OverseaPerformanceGroup legacy = group("E:" + prefix + "-legacy");
        OverseaPerformance moved = event("legacy", prefix, "V", legacy.getId());
        em.flush();

        OverseaGroupSnapshot snapshot = new OverseaGroupSnapshot("TM-9", "Hamilton", "genre", "https://tm/9", null,
                "Victoria Palace", "London", CountryCode.GB, CountryTag.GB,
                LocalDate.of(2031, 3, 1), null, LocalDateTime.of(2031, 1, 1, 10, 0), null, 2);
        groupJdbcRepository.updateCards(List.of(new GroupCard(target.getId(), snapshot)));
        groupJdbcRepository.assignGroups(List.of(new IdPair(moved.getId(), target.getId())));
        groupJdbcRepository.markMerged(List.of(new IdPair(legacy.getId(), target.getId())));

        OverseaPerformanceGroup saved = reload(target.getId());
        assertThat(saved.getTicketmasterId()).isEqualTo("TM-9");
        assertThat(saved.getCountry()).isEqualTo(CountryCode.GB);
        assertThat(saved.getCountryTag()).isEqualTo(CountryTag.GB);
        assertThat(saved.getStartDate()).isEqualTo(LocalDate.of(2031, 3, 1));
        assertThat(saved.getEndDate()).isNull();
        assertThat(saved.getEventCount()).isEqualTo(2);
        assertThat(em.find(OverseaPerformance.class, moved.getId()).getGroupId()).isEqualTo(target.getId());
        assertThat(em.find(OverseaPerformanceGroup.class, legacy.getId()).getMergedIntoGroupId()).isEqualTo(target.getId());
    }

    @Test
    @DisplayName("회차가 하나도 없는 묶음만 빈 묶음으로 찾는다")
    void emptyGroups() {
        OverseaPerformanceGroup used = group("A:" + prefix + "|V:V");
        OverseaPerformanceGroup empty = group("E:" + prefix + "-gone");
        event("1", prefix, "V", used.getId());
        em.flush();

        assertThat(groupRepository.findEmptyGroups()).extracting(OverseaPerformanceGroup::getId)
                .contains(empty.getId())
                .doesNotContain(used.getId());
        assertThat(performanceRepository.findAllByGroupKey("A:" + prefix + "|V:V")).hasSize(1);
    }
}

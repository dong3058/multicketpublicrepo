package com.yeogong.demo.appversion;

import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import com.yeogong.demo.appversion.repository.AppVersionRepository;
import com.yeogong.demo.config.infra.JpaConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AppVersionRepository} derived query 실제 쿼리 검증 (task.md 5~6번, "version값은 유일하게
 * 만든다").
 *
 * <p>"현재 버전" = 플랫폼별로 appliedDate가 가장 최근인(동률이면 id가 가장 큰) 행이라는 정의가
 * derived query 문자열로 정확히 구현됐는지가 핵심이라, mock으로는 검증이 안 되고 실제 Postgres에
 * 여러 건을 심어서 확인한다.</p>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@DisplayName("AppVersionRepository — 현재 버전/이력 조회 실제 쿼리 검증")
class AppVersionRepositoryTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private AppVersionRepository appVersionRepository;

    @Test
    @DisplayName("appliedDate가 가장 최근인 버전이 현재 버전으로 반환된다")
    void findCurrentVersion_returnsMostRecentAppliedDate() {
        persist(AppPlatform.IOS, 1, 0, 0, LocalDate.now().minusMonths(2));
        persist(AppPlatform.IOS, 1, 1, 0, LocalDate.now().minusDays(1));
        em.flush();
        em.clear();

        Optional<AppVersion> result = appVersionRepository.findFirstByPlatformOrderByAppliedDateDescIdDesc(AppPlatform.IOS);

        assertThat(result).isPresent();
        assertThat(result.get().getVersionString()).isEqualTo("1.1.0");
    }

    @Test
    @DisplayName("appliedDate가 동률이면 나중에 등록된(id가 더 큰) 버전이 현재 버전으로 반환된다")
    void findCurrentVersion_tieBreaksOnId() {
        LocalDate sameDate = LocalDate.now();
        persist(AppPlatform.ANDROID, 1, 0, 0, sameDate);
        AppVersion later = persist(AppPlatform.ANDROID, 1, 0, 1, sameDate);
        em.flush();
        em.clear();

        Optional<AppVersion> result = appVersionRepository.findFirstByPlatformOrderByAppliedDateDescIdDesc(AppPlatform.ANDROID);

        assertThat(result).isPresent();
        assertThat(result.get().getId()).isEqualTo(later.getId());
        assertThat(result.get().getVersionString()).isEqualTo("1.0.1");
    }

    @Test
    @DisplayName("플랫폼이 다르면 서로 섞이지 않는다")
    void findCurrentVersion_doesNotMixPlatforms() {
        persist(AppPlatform.IOS, 1, 0, 0, LocalDate.now());
        persist(AppPlatform.ANDROID, 2, 0, 0, LocalDate.now().plusDays(1));
        em.flush();
        em.clear();

        Optional<AppVersion> iosResult = appVersionRepository.findFirstByPlatformOrderByAppliedDateDescIdDesc(AppPlatform.IOS);

        assertThat(iosResult).isPresent();
        assertThat(iosResult.get().getVersionString()).isEqualTo("1.0.0");
    }

    @Test
    @DisplayName("등록된 버전이 없으면 empty를 반환한다")
    void findCurrentVersion_noneRegistered_returnsEmpty() {
        Optional<AppVersion> result = appVersionRepository.findFirstByPlatformOrderByAppliedDateDescIdDesc(AppPlatform.IOS);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("findByPlatformOrderByAppliedDateDescIdDesc는 해당 플랫폼 이력만 최신순으로 반환한다")
    void findByPlatform_returnsHistoryOrderedDesc() {
        persist(AppPlatform.IOS, 1, 0, 0, LocalDate.now().minusDays(2));
        persist(AppPlatform.IOS, 1, 1, 0, LocalDate.now());
        persist(AppPlatform.ANDROID, 9, 9, 0, LocalDate.now());
        em.flush();
        em.clear();

        List<AppVersion> result = appVersionRepository.findByPlatformOrderByAppliedDateDescIdDesc(AppPlatform.IOS);

        assertThat(result).extracting(AppVersion::getVersionString)
                .containsExactly("1.1.0", "1.0.0");
    }

    @Test
    @DisplayName("existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch — 등록된 조합만 true")
    void existsBySemver_onlyRegisteredCombinationIsTrue() {
        persist(AppPlatform.IOS, 1, 2, 3, LocalDate.now());
        em.flush();
        em.clear();

        assertThat(appVersionRepository.existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(
                AppPlatform.IOS, 1, 2, 3)).isTrue();
        // 다른 플랫폼은 같은 숫자 조합이어도 별개다.
        assertThat(appVersionRepository.existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(
                AppPlatform.ANDROID, 1, 2, 3)).isFalse();
        assertThat(appVersionRepository.existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(
                AppPlatform.IOS, 1, 2, 4)).isFalse();
    }

    @Test
    @DisplayName("같은 플랫폼에 동일한 semver를 두 번 저장하면 DB unique 제약으로 거부된다")
    void duplicateSemverWithinPlatform_violatesUniqueConstraint() {
        persist(AppPlatform.IOS, 1, 2, 3, LocalDate.now());
        em.flush();

        assertThatThrownBy(() -> {
            persist(AppPlatform.IOS, 1, 2, 3, LocalDate.now().plusDays(1));
            em.flush();
        // TestEntityManager.flush()는 스프링 예외 변환을 거치지 않아 Hibernate 원본 예외가 그대로 올라온다.
        }).isInstanceOfAny(DataIntegrityViolationException.class, ConstraintViolationException.class);
    }

    private AppVersion persist(AppPlatform platform, int major, int minor, int patch, LocalDate appliedDate) {
        return em.persist(new AppVersion(platform, major, minor, patch, appliedDate, null));
    }
}

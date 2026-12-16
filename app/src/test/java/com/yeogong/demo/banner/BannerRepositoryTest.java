package com.yeogong.demo.banner;

import com.yeogong.demo.config.infra.JpaConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link BannerRepository} 실제 쿼리 검증 — task.md 7-4, 추가 지시 1·2번·(2차) 1번.
 *
 * <p>정렬 기준이 displayOrder에서 exposureEndDate 오름차순으로 바뀐 것과, soft delete로 전환된
 * 것(deleted=false 필터)이 이번 세션의 핵심 변경이라 실제 쿼리로 검증한다.</p>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("BannerRepository — 실제 쿼리 검증")
class BannerRepositoryTest {

    @Autowired private BannerRepository bannerRepository;
    @Autowired private TestEntityManager em;

    private Banner persist(LocalDateTime start, LocalDateTime end) {
        return em.persistFlushFind(new Banner(null, "https://cdn.test/banner.jpg", null, start, end, null, null));
    }

    @Nested
    @DisplayName("findAllByDeletedFalseOrderByExposureEndDateAsc — 관리자 목록")
    class AdminList {

        @Test
        @DisplayName("노출 종료 일시 오름차순(곧 끝나는 배너 우선)으로 정렬되고, soft-delete된 배너는 제외한다")
        void ordersByExposureEndDateAscAndExcludesDeleted() {
            LocalDateTime now = LocalDateTime.now();
            Banner endsLatest = persist(now.minusDays(1), now.plusDays(10));
            Banner endsSoonest = persist(now.minusDays(1), now.plusDays(1));
            Banner deleted = persist(now.minusDays(1), now.plusDays(5));
            deleted.markDeleted();
            em.persistAndFlush(deleted);
            em.clear();

            List<Banner> result = bannerRepository.findAllByDeletedFalseOrderByExposureEndDateAsc();

            assertThat(result).extracting(Banner::getId)
                    .containsExactly(endsSoonest.getId(), endsLatest.getId());
        }
    }

    @Nested
    @DisplayName("공개 목록 — 노출 기간 필터 + 정렬")
    class PublicList {

        @Test
        @DisplayName("현재 시각이 노출 기간에 걸리는 배너만, 노출 종료 일시 오름차순으로 반환한다")
        void returnsOnlyCurrentlyExposedBannersSorted() {
            LocalDateTime now = LocalDateTime.now();
            Banner active1 = persist(now.minusDays(1), now.plusDays(5));
            Banner active2 = persist(now.minusDays(2), now.plusDays(1));
            persist(now.plusDays(1), now.plusDays(10)); // 아직 시작 전
            persist(now.minusDays(10), now.minusDays(1)); // 이미 종료
            em.clear();

            List<Banner> result = bannerRepository
                    .findByDeletedFalseAndExposureStartDateLessThanEqualAndExposureEndDateGreaterThanEqualOrderByExposureEndDateAsc(now, now);

            assertThat(result).extracting(Banner::getId)
                    .containsExactly(active2.getId(), active1.getId());
        }
    }

    @Nested
    @DisplayName("findByIdAndDeletedFalse — soft-delete된 배너는 존재하지 않는 것으로 취급")
    class FindByIdAndDeletedFalse {

        @Test
        @DisplayName("soft-delete된 배너는 empty를 반환한다")
        void deletedBanner_returnsEmpty() {
            LocalDateTime now = LocalDateTime.now();
            Banner banner = persist(now.minusDays(1), now.plusDays(1));
            banner.markDeleted();
            em.persistAndFlush(banner);
            em.clear();

            Optional<Banner> result = bannerRepository.findByIdAndDeletedFalse(banner.getId());

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("삭제되지 않은 배너는 정상 조회된다")
        void activeBanner_isFound() {
            LocalDateTime now = LocalDateTime.now();
            Banner banner = persist(now.minusDays(1), now.plusDays(1));
            em.clear();

            Optional<Banner> result = bannerRepository.findByIdAndDeletedFalse(banner.getId());

            assertThat(result).isPresent();
        }
    }
}

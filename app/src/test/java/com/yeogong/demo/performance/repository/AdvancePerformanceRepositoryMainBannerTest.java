package com.yeogong.demo.performance.repository;

import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.genre.GenreAssociation;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.reponse.MainBannerPerformanceDto;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AdvancePerformanceRepository#findMainBannerCandidates} 실제 쿼리 검증 — 메인 배너
 * 후보 선정 조건(창작자/KOPIS 구분, 예매 미오픈, 비종료, 비삭제, 비노출 KOPIS 제외, 정렬·limit).
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvancePerformanceRepository.class, FavoriteRepositoryAdvance.class, BlockRepositoryAdvance.class,
        PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("AdvancePerformanceRepository — findMainBannerCandidates")
class AdvancePerformanceRepositoryMainBannerTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private AdvancePerformanceRepository repository;

    @Autowired
    private GenreRepository genreRepository;

    @Nested
    @DisplayName("창작자 등록 공연 (creatorRegistered = true)")
    class CreatorRegistered {

        @Test
        @DisplayName("kopisId가 없는 공연만 반환되고, ticketOpenDate 오름차순으로 정렬된다")
        void returnsOnlyCreatorPerformances_orderedByTicketOpenDateAsc() {
            LocalDateTime now = LocalDateTime.now();
            Performance late = persistCreatorPerformance("늦게 열림", now.plusDays(10));
            Performance soon = persistCreatorPerformance("곧 열림", now.plusDays(1));
            persistKopisPerformance("KOPIS 공연", now.plusDays(2), true);
            em.flush();
            em.clear();

            List<MainBannerPerformanceDto> result = repository.findMainBannerCandidates(true, now, 5);

            assertThat(result).extracting(MainBannerPerformanceDto::getId)
                    .containsExactly(soon.getId(), late.getId());
        }

        @Test
        @DisplayName("limit을 넘는 수만큼은 반환되지 않는다")
        void limitIsRespected() {
            LocalDateTime now = LocalDateTime.now();
            for (int i = 0; i < 3; i++) {
                persistCreatorPerformance("공연" + i, now.plusDays(i + 1));
            }
            em.flush();
            em.clear();

            List<MainBannerPerformanceDto> result = repository.findMainBannerCandidates(true, now, 2);

            assertThat(result).hasSize(2);
        }

        @Test
        @DisplayName("이미 예매가 열린(ticketOpenDate가 now 이전) 공연은 제외된다")
        void alreadyOpenPerformance_excluded() {
            LocalDateTime now = LocalDateTime.now();
            persistCreatorPerformance("이미 열림", now.minusDays(1));
            Performance notYetOpen = persistCreatorPerformance("아직 안 열림", now.plusDays(1));
            em.flush();
            em.clear();

            List<MainBannerPerformanceDto> result = repository.findMainBannerCandidates(true, now, 5);

            assertThat(result).extracting(MainBannerPerformanceDto::getId)
                    .containsExactly(notYetOpen.getId());
        }

        @Test
        @DisplayName("이미 종료된(end_date가 now 이전) 공연은 제외된다")
        void endedPerformance_excluded() {
            LocalDateTime now = LocalDateTime.now();
            Performance ended = em.persist(Performance.builder()
                    .title("종료됨")
                    .venue_name("테스트 극장")
                    .start_date(now.minusDays(30))
                    .end_date(now.minusDays(1))
                    .ticketOpenDate(now.plusDays(1))
                    .area("서울특별시")
                    .isOpenRun(false)
                    .runTime("120분")
                    .ageLimit(0)
                    .price(10_000L)
                    .build());
            Performance notEnded = persistCreatorPerformance("안 끝남", now.plusDays(1));
            em.flush();
            em.clear();

            List<MainBannerPerformanceDto> result = repository.findMainBannerCandidates(true, now, 5);

            assertThat(result).extracting(MainBannerPerformanceDto::getId)
                    .containsExactly(notEnded.getId())
                    .doesNotContain(ended.getId());
        }

        @Test
        @DisplayName("삭제된(deleted=true) 공연은 제외된다")
        void deletedPerformance_excluded() {
            LocalDateTime now = LocalDateTime.now();
            Performance deleted = persistCreatorPerformance("삭제됨", now.plusDays(1));
            deleted.updateDeleted();
            Performance notDeleted = persistCreatorPerformance("안 삭제됨", now.plusDays(2));
            em.flush();
            em.clear();

            List<MainBannerPerformanceDto> result = repository.findMainBannerCandidates(true, now, 5);

            assertThat(result).extracting(MainBannerPerformanceDto::getId)
                    .containsExactly(notDeleted.getId())
                    .doesNotContain(deleted.getId());
        }

        @Test
        @DisplayName("응답 필드(id·posterUrl·title·startDate·endDate·venueName)가 그대로 매핑된다")
        void fieldsAreMappedCorrectly() {
            LocalDateTime now = LocalDateTime.now();
            Performance performance = em.persist(Performance.builder()
                    .title("필드 검증 공연")
                    .venue_name("검증 극장")
                    .start_date(now.plusDays(5))
                    .end_date(now.plusDays(10))
                    .ticketOpenDate(now.plusDays(1))
                    .area("서울특별시")
                    .isOpenRun(false)
                    .posterUrl("https://example.com/poster.jpg")
                    .runTime("120분")
                    .ageLimit(0)
                    .price(10_000L)
                    .build());
            em.flush();
            em.clear();

            MainBannerPerformanceDto dto = repository.findMainBannerCandidates(true, now, 5).get(0);

            assertThat(dto.getId()).isEqualTo(performance.getId());
            assertThat(dto.getPosterUrl()).isEqualTo("https://example.com/poster.jpg");
            assertThat(dto.getTitle()).isEqualTo("필드 검증 공연");
            assertThat(dto.getStartDate()).isEqualToIgnoringNanos(now.plusDays(5));
            assertThat(dto.getEndDate()).isEqualToIgnoringNanos(now.plusDays(10));
            assertThat(dto.getVenueName()).isEqualTo("검증 극장");
        }
    }

    @Nested
    @DisplayName("KOPIS 수집 공연 (creatorRegistered = false)")
    class KopisCollected {

        @Test
        @DisplayName("kopisId가 없는(창작자 등록) 공연은 결과에 포함되지 않는다")
        void creatorPerformance_excluded() {
            LocalDateTime now = LocalDateTime.now();
            persistCreatorPerformance("창작자 공연", now.plusDays(1));
            Performance kopis = persistKopisPerformance("KOPIS 공연", now.plusDays(1), true);
            em.flush();
            em.clear();

            List<MainBannerPerformanceDto> result = repository.findMainBannerCandidates(false, now, 5);

            assertThat(result).extracting(MainBannerPerformanceDto::getId)
                    .containsExactly(kopis.getId());
        }

        @Test
        @DisplayName("비수집 장르만 연결돼(visibleGenre 없음) 숨겨진 KOPIS 공연은 제외된다")
        void hiddenKopisPerformance_excluded() {
            LocalDateTime now = LocalDateTime.now();
            persistKopisPerformance("숨겨진 KOPIS 공연", now.plusDays(1), false);
            Performance visible = persistKopisPerformance("보이는 KOPIS 공연", now.plusDays(2), true);
            em.flush();
            em.clear();

            List<MainBannerPerformanceDto> result = repository.findMainBannerCandidates(false, now, 5);

            assertThat(result).extracting(MainBannerPerformanceDto::getId)
                    .containsExactly(visible.getId());
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  헬퍼
    // ══════════════════════════════════════════════════════════════════

    private Performance persistCreatorPerformance(String title, LocalDateTime ticketOpenDate) {
        return em.persist(Performance.builder()
                .title(title)
                .venue_name("테스트 극장")
                .start_date(ticketOpenDate.plusDays(30))
                .end_date(ticketOpenDate.plusDays(90))
                .ticketOpenDate(ticketOpenDate)
                .area("서울특별시")
                .isOpenRun(false)
                .runTime("120분")
                .ageLimit(0)
                .price(10_000L)
                .build());
    }

    private Performance persistKopisPerformance(String title, LocalDateTime ticketOpenDate, boolean withVisibleGenre) {
        Performance performance = em.persist(Performance.builder()
                .kopisId("KOPIS-" + UUID.randomUUID())
                .title(title)
                .venue_name("테스트 극장")
                .start_date(ticketOpenDate.plusDays(30))
                .end_date(ticketOpenDate.plusDays(90))
                .ticketOpenDate(ticketOpenDate)
                .area("서울특별시")
                .isOpenRun(false)
                .runTime("120분")
                .ageLimit(0)
                .price(10_000L)
                .build());
        if (withVisibleGenre) {
            // Genre는 다른 테스트 클래스·GenreInitializer와 공유하는 고정 카탈로그라, 무조건 persist하면
            // 같은 genre_type을 먼저 만든 쪽과 유니크 제약 충돌이 난다 — 있으면 재사용한다.
            GenreEntity genre = genreRepository.findByGenreType(GenreType.PLAY).orElseGet(() -> em.persist(GenreEntity.of(GenreType.PLAY)));
            em.persist(GenreAssociation.forPerformance(performance, genre));
        }
        return performance;
    }
}

package com.yeogong.demo.favorite;

import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.dto.FavoriteCursorResponse;
import com.yeogong.demo.favorite.dto.FavoriteItemDto;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.genre.GenreAssociation;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link FavoriteRepositoryAdvance} 실제 쿼리 검증 — task.md 5-2.
 *
 * <ul>
 *   <li>실 PostgreSQL 사용 (Replace.NONE) — application-test.yaml 기반</li>
 *   <li>각 테스트는 기본 @Transactional 롤백으로 격리</li>
 *   <li>JpaConfig import → JPAQueryFactory 제공</li>
 * </ul>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, FavoriteRepositoryAdvance.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("FavoriteRepositoryAdvance — 즐겨찾기 목록 실제 쿼리 검증")
class FavoriteRepositoryAdvanceTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private FavoriteRepositoryAdvance favoriteRepositoryAdvance;

    @Autowired
    private GenreRepository genreRepository;

    private Member member;
    private Member creatorMember;

    @BeforeEach
    void setUp() {
        member = persistMember("favorite-test@test.com");
        creatorMember = persistMember("creator-favorite-test@test.com");
    }

    // ════════════════════════════════════════════════════════════════════
    //  국내 공연 즐겨찾기 — nextSessionDate / genres / isFree
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getFavoritesForPerformance")
    class GetFavoritesForPerformance {

        @Test
        @DisplayName("미래 회차가 여럿이면 가장 가까운 회차 시작 일시가 nextSessionDate로 채워진다")
        void nextSessionDate_isEarliestUpcomingSession() {
            Performance performance = persistPerformance(10_000L);
            persistTicketDate(performance, LocalDateTime.now().plusDays(10));
            TicketDate nearest = persistTicketDate(performance, LocalDateTime.now().plusDays(3));
            persistTicketDate(performance, LocalDateTime.now().plusDays(20));
            persistFavorite(member, performance.getId(), PerformanceType.PERFORMANCE);
            em.flush();
            em.clear();

            FavoriteCursorResponse response = favoriteRepositoryAdvance
                    .getFavoritesForPerformance(member.getId(), null, null, null);

            assertThat(response.getItems()).hasSize(1);
            assertThat(response.getItems().get(0).getNextSessionDate())
                    .isEqualToIgnoringNanos(nearest.getEnableDate());
        }

        @Test
        @DisplayName("지난 회차만 있으면 nextSessionDate는 null이다")
        void onlyPastSessions_nextSessionDateIsNull() {
            Performance performance = persistPerformance(10_000L);
            persistTicketDate(performance, LocalDateTime.now().minusDays(3));
            persistFavorite(member, performance.getId(), PerformanceType.PERFORMANCE);
            em.flush();
            em.clear();

            FavoriteCursorResponse response = favoriteRepositoryAdvance
                    .getFavoritesForPerformance(member.getId(), null, null, null);

            assertThat(response.getItems()).hasSize(1);
            assertThat(response.getItems().get(0).getNextSessionDate()).isNull();
        }

        @Test
        @DisplayName("price가 0이면 isFree=true, 장르는 genreAssociations 그대로 채워진다")
        void freePerformance_isFreeTrue_andGenresMapped() {
            Performance performance = persistPerformance(0L);
            persistGenre(performance, GenreType.MUSICAL);
            persistFavorite(member, performance.getId(), PerformanceType.PERFORMANCE);
            em.flush();
            em.clear();

            FavoriteCursorResponse response = favoriteRepositoryAdvance
                    .getFavoritesForPerformance(member.getId(), null, null, null);

            FavoriteItemDto item = response.getItems().get(0);
            assertThat(item.isFree()).isTrue();
            assertThat(item.getGenres()).containsExactly(GenreType.MUSICAL);
        }

        @Test
        @DisplayName("price가 0보다 크면 isFree=false다")
        void paidPerformance_isFreeFalse() {
            Performance performance = persistPerformance(30_000L);
            persistFavorite(member, performance.getId(), PerformanceType.PERFORMANCE);
            em.flush();
            em.clear();

            FavoriteCursorResponse response = favoriteRepositoryAdvance
                    .getFavoritesForPerformance(member.getId(), null, null, null);

            assertThat(response.getItems().get(0).isFree()).isFalse();
        }

        @Test
        @DisplayName("요청한 genre/region 필터 값이 응답의 appliedGenre/appliedRegion에 그대로 담긴다")
        void appliedFilters_echoedBackInResponse() {
            Performance performance = persistPerformance(10_000L);
            persistGenre(performance, GenreType.MUSICAL);
            persistFavorite(member, performance.getId(), PerformanceType.PERFORMANCE);
            em.flush();
            em.clear();

            FavoriteCursorResponse response = favoriteRepositoryAdvance
                    .getFavoritesForPerformance(member.getId(), GenreType.MUSICAL, Region.SEOUL, null);

            assertThat(response.getAppliedGenre()).isEqualTo(GenreType.MUSICAL);
            assertThat(response.getAppliedRegion()).isEqualTo(Region.SEOUL);
            assertThat(response.getAppliedCountryTag()).isNull();
        }

        @Test
        @DisplayName("필터를 지정하지 않으면 appliedGenre/appliedRegion 모두 null이다")
        void noFilters_appliedFieldsAreNull() {
            Performance performance = persistPerformance(10_000L);
            persistFavorite(member, performance.getId(), PerformanceType.PERFORMANCE);
            em.flush();
            em.clear();

            FavoriteCursorResponse response = favoriteRepositoryAdvance
                    .getFavoritesForPerformance(member.getId(), null, null, null);

            assertThat(response.getAppliedGenre()).isNull();
            assertThat(response.getAppliedRegion()).isNull();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  해외 공연 즐겨찾기 — venueName / countryTag / url / appliedCountryTag
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getFavoritesForOversea")
    class GetFavoritesForOversea {

        @Test
        @DisplayName("venueName·countryTag·url이 공연 묶음 값 그대로 채워진다")
        void overseaFields_mappedFromEntity() {
            OverseaPerformanceGroup overseaPerformance = persistOverseaPerformance(
                    "Radiohead Live", "https://ticketmaster.com/event/1", "Madison Square Garden", CountryCode.US);
            persistFavorite(member, overseaPerformance.getId(), PerformanceType.OVERSEA);
            em.flush();
            em.clear();

            FavoriteCursorResponse response = favoriteRepositoryAdvance
                    .getFavoritesForOversea(member.getId(), null, null);

            FavoriteItemDto item = response.getItems().get(0);
            assertThat(item.getVenueName()).isEqualTo("Madison Square Garden");
            assertThat(item.getCountryTag()).isEqualTo(CountryTag.US);
            assertThat(item.getUrl()).isEqualTo("https://ticketmaster.com/event/1");
        }

        @Test
        @DisplayName("요청한 countryTag 필터 값이 응답의 appliedCountryTag에 그대로 담긴다")
        void appliedCountryTag_echoedBackInResponse() {
            OverseaPerformanceGroup overseaPerformance = persistOverseaPerformance(
                    "Coldplay", "https://ticketmaster.com/event/2", "Wembley Stadium", CountryCode.GB);
            persistFavorite(member, overseaPerformance.getId(), PerformanceType.OVERSEA);
            em.flush();
            em.clear();

            FavoriteCursorResponse response = favoriteRepositoryAdvance
                    .getFavoritesForOversea(member.getId(), CountryTag.GB, null);

            assertThat(response.getAppliedCountryTag()).isEqualTo(CountryTag.GB);
            assertThat(response.getAppliedGenre()).isNull();
            assertThat(response.getAppliedRegion()).isNull();
        }

        @Test
        @DisplayName("국내 항목과 달리 genres는 빈 리스트, isFree는 false, nextSessionDate는 null이다")
        void overseaItem_domesticOnlyFieldsAreEmpty() {
            OverseaPerformanceGroup overseaPerformance = persistOverseaPerformance(
                    "Coldplay", "https://ticketmaster.com/event/3", "Stade de France", CountryCode.fromCode("FR"));
            persistFavorite(member, overseaPerformance.getId(), PerformanceType.OVERSEA);
            em.flush();
            em.clear();

            FavoriteItemDto item = favoriteRepositoryAdvance
                    .getFavoritesForOversea(member.getId(), null, null)
                    .getItems().get(0);

            assertThat(item.getGenres()).isEmpty();
            assertThat(item.isFree()).isFalse();
            assertThat(item.getNextSessionDate()).isNull();
        }
    }

    // ─────────────────────────────────────────────────────────────
    // 픽스처 헬퍼
    // ─────────────────────────────────────────────────────────────

    private Member persistMember(String email) {
        return em.persist(Member.builder()
                .email(email)
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Performance persistPerformance(Long price) {
        Performance performance = Performance.builder()
                .title("테스트 공연")
                .venue_name("테스트 공연장")
                .posterUrl("https://example.com/poster.jpg")
                .area("서울특별시")
                .member(creatorMember)
                .price(price)
                .build();
        return em.persist(performance);
    }

    private TicketDate persistTicketDate(Performance performance, LocalDateTime enableDate) {
        return em.persist(TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), performance))
                .enableDate(enableDate)
                .amountLeft(50L)
                .build());
    }

    private void persistGenre(Performance performance, GenreType genreType) {
        // Genre는 다른 테스트 클래스·GenreInitializer와 공유하는 고정 카탈로그라, 무조건 persist하면
        // 같은 genre_type을 먼저 만든 쪽과 유니크 제약 충돌이 난다 — 있으면 재사용한다.
        GenreEntity genre = genreRepository.findByGenreType(genreType).orElseGet(() -> em.persist(GenreEntity.of(genreType)));
        em.persist(GenreAssociation.forPerformance(performance, genre));
    }

    // 해외 즐겨찾기의 refId는 공연 묶음 id라 묶음을 저장한다.
    private OverseaPerformanceGroup persistOverseaPerformance(String name, String url, String venueName, CountryCode country) {
        String ticketmasterId = "TM-" + UUID.randomUUID();
        return em.persist(OverseaPerformanceGroup.builder()
                .groupKey("E:" + ticketmasterId)
                .ticketmasterId(ticketmasterId)
                .name(name)
                .genreId("KnvZfZ7v7l1")
                .url(url)
                .imageUrl("https://img.example.com/1.jpg")
                .venueName(venueName)
                .city("City")
                .country(country)
                .countryTag(CountryTag.from(country))
                .startDate(LocalDate.now().plusMonths(1))
                .endDate(LocalDate.now().plusMonths(1))
                .eventCount(1)
                .build());
    }

    private Favorite persistFavorite(Member member, Long refId, PerformanceType performanceType) {
        return em.persist(Favorite.builder()
                .member(member)
                .refId(refId)
                .performanceType(performanceType)
                .build());
    }
}

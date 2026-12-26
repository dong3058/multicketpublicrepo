package com.yeogong.demo.genre;

import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 비수집 장르(클래식/국악/대중음악/무용/서커스·마술/복합)를 DB는 건드리지 않고 조회 단계에서만 가리는 규칙
 * ({@link CollectedGenrePolicy})이 실제 쿼리에서 동작하는지 확인한다. keyword로 이 테스트가 만든 공연만 걸러낸다.
 */
@DataJpaTest
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvancePerformanceRepository.class, FavoriteRepositoryAdvance.class,
        BlockRepositoryAdvance.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("CollectedGenrePolicy — 비수집 장르 KOPIS 공연 가리기")
class CollectedGenrePolicyRepositoryTest {

    private static final String KEYWORD = "CGPolicyShow";

    @Autowired private TestEntityManager em;
    @Autowired private AdvancePerformanceRepository repository;
    @Autowired private FavoriteRepositoryAdvance favoriteRepository;
    @Autowired private GenreRepository genreRepository;

    private final Map<GenreType, GenreEntity> genres = new EnumMap<>(GenreType.class);

    // Genre는 다른 테스트 클래스·GenreInitializer와 공유하는 고정 카탈로그라, 무조건 persist하면
    // 같은 genre_type을 먼저 만든 쪽과 유니크 제약 충돌이 난다 — 있으면 재사용한다.
    private GenreEntity genre(GenreType type) {
        return genres.computeIfAbsent(type,
                t -> genreRepository.findByGenreType(t).orElseGet(() -> em.persist(GenreEntity.of(t))));
    }

    private Performance persist(String kopisId, String title, GenreType... types) {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        Performance performance = Performance.builder()
                .kopisId(kopisId)
                .title(KEYWORD + " " + title)
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .start_date(start)
                .end_date(start.plusDays(30))
                .isOpenRun(false)
                .build();
        // 연결 생성 시 blocked(비수집 장르 여부)가 채워진다 - 연결은 cascade로 함께 저장된다.
        performance.replaceGenres(java.util.Arrays.stream(types).map(this::genre).toList());
        return em.persist(performance);
    }

    private PerformancePageRequest request(GenreType genre) {
        PerformancePageRequest req = new PerformancePageRequest();
        ReflectionTestUtils.setField(req, "keyword", KEYWORD);
        ReflectionTestUtils.setField(req, "genre", genre);
        return req;
    }

    private List<Long> ids(ResponsePerformanceDto dto) {
        return dto.getPerformanceListDtoList().stream().map(PerformanceListDto::getId).toList();
    }

    private PerformanceListDto find(ResponsePerformanceDto dto, Performance p) {
        return dto.getPerformanceListDtoList().stream().filter(d -> d.getId().equals(p.getId())).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("목록 — 차단되지 않은 장르 연결이 없는 KOPIS 공연(비수집 장르만/장르 없음)은 빠지고, 있는 KOPIS와 창작자 공연은 남는다")
    void list_hidesOnlyNonCollectedKopis() {
        Performance hidden = persist("K-1", "classical", GenreType.CLASSICAL, GenreType.DANCE);
        Performance mixed = persist("K-2", "festival+popular", GenreType.POPULAR_MUSIC, GenreType.FESTIVAL);
        Performance play = persist("K-3", "play", GenreType.PLAY);
        Performance noGenre = persist("K-4", "no genre");
        Performance freeClassical = persist("K-6", "free classical", GenreType.CLASSICAL, GenreType.FREE);
        Performance onlyBlocked = persist("K-7", "classical only", GenreType.CLASSICAL);
        Performance creator = persist(null, "creator classical", GenreType.CLASSICAL);
        em.flush();
        em.clear();

        ResponsePerformanceDto result = repository.getPerformances(request(null), null);

        // FREE도 다른 수집 장르와 똑같이 취급하므로 무료 클래식 공연은 FREE 연결 때문에 보인다(장르 표시는 FREE만)
        assertThat(ids(result)).doesNotContain(hidden.getId(), noGenre.getId(), onlyBlocked.getId())
                .contains(mixed.getId(), play.getId(), creator.getId(), freeClassical.getId());
        assertThat(find(result, freeClassical).getGenres()).containsExactly(GenreType.FREE);
    }

    @Test
    @DisplayName("응답의 장르 — 차단된 연결(비수집 장르)은 KOPIS/창작자 공연 모두 응답에서 빠진다")
    void list_stripsNonCollectedGenreLabels_onlyForKopis() {
        Performance mixed = persist("K-2", "festival+popular", GenreType.POPULAR_MUSIC, GenreType.FESTIVAL);
        Performance creator = persist(null, "creator classical", GenreType.CLASSICAL);
        em.flush();
        em.clear();

        ResponsePerformanceDto result = repository.getPerformances(request(null), null);

        assertThat(find(result, mixed).getGenres()).containsExactly(GenreType.FESTIVAL);
        assertThat(find(result, creator).getGenres()).isEmpty();
    }

    @Test
    @DisplayName("장르 필터 — 비수집 장르 값은 적용하지 않고(응답 appliedGenre도 null), 수집 장르 필터는 그대로 동작한다")
    void genreFilter_ignoresNonCollected_butKeepsCollected() {
        Performance play = persist("K-3", "play", GenreType.PLAY);
        Performance musical = persist("K-5", "musical", GenreType.MUSICAL);
        em.flush();
        em.clear();

        ResponsePerformanceDto ignored = repository.getPerformances(request(GenreType.CLASSICAL), null);
        assertThat(ids(ignored)).contains(play.getId(), musical.getId());
        assertThat(ignored.getAppliedGenre()).isNull();

        ResponsePerformanceDto applied = repository.getPerformances(request(GenreType.PLAY), null);
        assertThat(ids(applied)).contains(play.getId()).doesNotContain(musical.getId());
        assertThat(applied.getAppliedGenre()).isEqualTo(GenreType.PLAY);
    }

    @Test
    @DisplayName("상세 노출 여부(isVisible) — 가려진 KOPIS 공연만 false")
    void isVisible_falseOnlyForHiddenKopis() {
        Performance hidden = persist("K-1", "classical", GenreType.CLASSICAL);
        Performance mixed = persist("K-2", "festival+popular", GenreType.POPULAR_MUSIC, GenreType.FESTIVAL);
        Performance creator = persist(null, "creator classical", GenreType.CLASSICAL);
        em.flush();
        em.clear();

        assertThat(repository.isVisible(hidden.getId())).isFalse();
        assertThat(repository.isVisible(mixed.getId())).isTrue();
        assertThat(repository.isVisible(creator.getId())).isTrue();
    }

    @Test
    @DisplayName("상세 회차(findVisibleDetailLiveRows) — 노출 조건은 isVisible과 같고, 가려진 공연·없는 공연은 empty")
    void findVisibleDetailLiveRows_followsVisibilityRule() {
        Performance hidden = persist("K-1", "classical", GenreType.CLASSICAL);
        Performance noDates = persist(null, "creator no dates", GenreType.PLAY);
        em.flush();
        em.clear();

        assertThat(repository.findVisibleDetailLiveRows(hidden.getId(), null)).isEmpty();
        assertThat(repository.findVisibleDetailLiveRows(Long.MAX_VALUE, null)).isEmpty();
        // 회차가 없는 공연도 보이는 공연이라 empty가 아니라 빈 목록이다.
        assertThat(repository.findVisibleDetailLiveRows(noDates.getId(), null)).map(r -> r.ticketDates()).contains(java.util.List.of());
    }

    @Test
    @DisplayName("상세 회차(findVisibleDetailLiveRows) — 삭제된 회차는 빼고 공연일 내림차순으로 돌려준다")
    void findVisibleDetailLiveRows_excludesDeletedAndOrdersByEnableDateDesc() {
        Performance show = persist(null, "creator with dates", GenreType.PLAY);
        LocalDateTime base = LocalDateTime.now().plusDays(5).withNano(0);
        com.yeogong.demo.ticket.entity.TicketDate early = em.persist(com.yeogong.demo.ticket.entity.TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), show)).enableDate(base).amountLeft(10L).build());
        com.yeogong.demo.ticket.entity.TicketDate late = em.persist(com.yeogong.demo.ticket.entity.TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), show)).enableDate(base.plusDays(1)).amountLeft(20L).build());
        com.yeogong.demo.ticket.entity.TicketDate deleted = com.yeogong.demo.ticket.entity.TicketDate.builder()
                .season(SeasonFixture.persistFirst(em.getEntityManager(), show)).enableDate(base.plusDays(2)).amountLeft(30L).build();
        deleted.softDelete();
        em.persist(deleted);
        em.flush();
        em.clear();

        java.util.List<com.yeogong.demo.ticket.dto.TicketDateRow> rows =
                repository.findVisibleDetailLiveRows(show.getId(), null).orElseThrow().ticketDates();

        assertThat(rows).extracting(com.yeogong.demo.ticket.dto.TicketDateRow::id)
                .containsExactly(late.getId(), early.getId());
        assertThat(rows).extracting(com.yeogong.demo.ticket.dto.TicketDateRow::amountLeft)
                .containsExactly(20L, 10L);
        assertThat(rows.get(0).enableDate()).isEqualTo(base.plusDays(1));
    }

    @Test
    @DisplayName("임박 목록/자동완성 — 가려진 KOPIS 공연이 나오지 않는다")
    void imminentAndAutoComplete_excludeHidden() {
        Performance hidden = persist("K-1", "classical", GenreType.CLASSICAL);
        Performance play = persist("K-3", "play", GenreType.PLAY);
        em.flush();
        em.clear();

        List<Long> imminent = repository.getImminentPerformances(0L, null, null)
                .getPerformanceListDtoList().stream().map(PerformanceListDto::getId).toList();
        assertThat(imminent).contains(play.getId()).doesNotContain(hidden.getId());

        List<String> autoCompleteIds = repository.findAllForAutoComplete().stream().map(AutoCompleteData::getId).toList();
        // 자동완성 문서 id는 "{refId}_{performanceType}" 합성 키다
        assertThat(autoCompleteIds).contains(play.getId() + "_PERFORMANCE").doesNotContain(hidden.getId() + "_PERFORMANCE");
    }

    @Test
    @DisplayName("즐겨찾기 목록 — 가려진 KOPIS 공연은 빠지고 장르 필터에 비수집 장르를 줘도 적용되지 않는다")
    void favorites_excludeHidden() {
        Member member = em.persist(Member.builder()
                .email("cg@test.com")
                .nickName("관객")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
        Performance hidden = persist("K-1", "classical", GenreType.CLASSICAL);
        Performance play = persist("K-3", "play", GenreType.PLAY);
        em.persist(Favorite.builder().member(member).refId(hidden.getId()).performanceType(PerformanceType.PERFORMANCE).build());
        em.persist(Favorite.builder().member(member).refId(play.getId()).performanceType(PerformanceType.PERFORMANCE).build());
        em.flush();
        em.clear();

        var result = favoriteRepository.getFavoritesForPerformance(member.getId(), GenreType.CLASSICAL, null, null);

        assertThat(result.getItems()).extracting(i -> i.getRefId()).containsExactly(play.getId());
        assertThat(result.getAppliedGenre()).isNull();
    }

    private Member member(String email) {
        return em.persist(Member.builder()
                .email(email)
                .nickName("관객")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private void favorite(Member member, Performance p, boolean deleted) {
        Favorite f = Favorite.builder().member(member).refId(p.getId()).performanceType(PerformanceType.PERFORMANCE).build();
        if (deleted) f.softDelete();
        em.persist(f);
    }

    @Test
    @DisplayName("목록 즐겨찾기 LEFT JOIN — 내 즐겨찾기만 true, 삭제된 즐겨찾기·다른 회원 즐겨찾기는 false, 공연은 빠지지 않는다")
    void list_favoriteLeftJoin_marksOnlyMyActiveFavorites() {
        Member me = member("fav-me@test.com");
        Member other = member("fav-other@test.com");
        Performance mine = persist(null, "mine", GenreType.PLAY);
        Performance removed = persist(null, "removed", GenreType.PLAY);
        Performance othersOnly = persist(null, "others", GenreType.PLAY);
        Performance none = persist(null, "none", GenreType.PLAY);
        favorite(me, mine, false);
        favorite(other, mine, false);
        favorite(me, removed, true);
        favorite(other, othersOnly, false);
        em.flush();
        em.clear();

        ResponsePerformanceDto loggedIn = repository.getPerformances(request(null), me.getId());
        ResponsePerformanceDto anonymous = repository.getPerformances(request(null), null);

        // 다른 회원이 같은 공연을 즐겨찾기해도 행이 중복되지 않는다(JOIN 조건에 회원이 들어감)
        assertThat(ids(loggedIn)).containsExactlyInAnyOrder(mine.getId(), removed.getId(), othersOnly.getId(), none.getId());
        assertThat(find(loggedIn, mine).isFavorite()).isTrue();
        assertThat(find(loggedIn, removed).isFavorite()).isFalse();
        assertThat(find(loggedIn, othersOnly).isFavorite()).isFalse();
        assertThat(find(loggedIn, none).isFavorite()).isFalse();
        assertThat(anonymous.getPerformanceListDtoList()).allMatch(d -> !d.isFavorite());
    }

    @Test
    @DisplayName("상세 즐겨찾기 LEFT JOIN — 회차가 여러 개여도 회차는 그대로, 즐겨찾기 여부는 회원별로 정해진다")
    void detailLiveRows_favoriteLeftJoin() {
        Member me = member("fav-detail@test.com");
        Member stranger = member("fav-stranger@test.com");
        Performance show = persist(null, "fav detail", GenreType.PLAY);
        LocalDateTime base = LocalDateTime.now().plusDays(5).withNano(0);
        em.persist(com.yeogong.demo.ticket.entity.TicketDate.builder().season(SeasonFixture.persistFirst(em.getEntityManager(), show)).enableDate(base).amountLeft(10L).build());
        em.persist(com.yeogong.demo.ticket.entity.TicketDate.builder().season(SeasonFixture.persistFirst(em.getEntityManager(), show)).enableDate(base.plusDays(1)).amountLeft(20L).build());
        Performance noDates = persist(null, "fav no dates", GenreType.PLAY);
        favorite(me, show, false);
        favorite(me, noDates, false);
        em.flush();
        em.clear();

        var mine = repository.findVisibleDetailLiveRows(show.getId(), me.getId()).orElseThrow();
        var strangers = repository.findVisibleDetailLiveRows(show.getId(), stranger.getId()).orElseThrow();
        var anonymous = repository.findVisibleDetailLiveRows(show.getId(), null).orElseThrow();
        var mineNoDates = repository.findVisibleDetailLiveRows(noDates.getId(), me.getId()).orElseThrow();

        assertThat(mine.favorite()).isTrue();
        assertThat(mine.ticketDates()).hasSize(2);
        assertThat(strangers.favorite()).isFalse();
        assertThat(strangers.ticketDates()).hasSize(2);
        assertThat(anonymous.favorite()).isFalse();
        // 회차가 없어도 즐겨찾기 여부는 읽힌다
        assertThat(mineNoDates.favorite()).isTrue();
        assertThat(mineNoDates.ticketDates()).isEmpty();
    }
}

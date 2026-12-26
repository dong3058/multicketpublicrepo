package com.yeogong.demo.performance.repository;

import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.CastStaff;
import com.yeogong.demo.performance.dto.reponse.ImminentPerformanceResponse;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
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
 * 공개 목록·임박 목록이 비로그인 요청 1건에 SQL을 몇 번 보내는지 고정한다 — 엔티티 전체 대신 필요한 컬럼만 읽고
 * 장르는 페이지 단위로 한 번에 붙여 2번이어야 한다(예전에는 crewInfos EAGER 컬렉션·장르 연결·장르까지 4번이었다,
 * k6 부하 테스트에서 커넥션 점유의 주원인). 응답 장르가 예전과 같은 규칙(차단되지 않은 연결만)인지도 함께 본다.
 */
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvancePerformanceRepository.class, FavoriteRepositoryAdvance.class,
        BlockRepositoryAdvance.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("공개 목록·임박 목록 — 요청당 SQL 개수")
class PerformanceListQueryCountTest {

    private static final String KEYWORD = "QCountShow";

    @Autowired private TestEntityManager em;
    @Autowired private AdvancePerformanceRepository repository;
    @Autowired private EntityManagerFactory emf;
    @Autowired private GenreRepository genreRepository;

    private final Map<GenreType, GenreEntity> genres = new EnumMap<>(GenreType.class);
    private Statistics stats;

    @BeforeEach
    void setUp() {
        // 한 페이지(10건)를 넘기도록 12건 — 출연진(EAGER 컬렉션)과 장르 연결을 모두 단다. 짝수는 KOPIS 공연이고,
        // 그중 0번은 비수집 장르(CLASSICAL) 연결이 섞여 있어 응답 장르에서 빠져야 한다.
        for (int i = 0; i < 12; i++) {
            LocalDateTime start = LocalDateTime.now().plusDays(1).plusHours(i);
            Performance p = Performance.builder()
                    .kopisId(i % 2 == 0 ? "QC-" + i : null)
                    .title(KEYWORD + " " + i).venue_name("극장").area("서울특별시")
                    .start_date(start).end_date(start.plusDays(30)).isOpenRun(false).build();
            p.replaceGenres(i == 0
                    ? List.of(genre(GenreType.PLAY), genre(GenreType.CLASSICAL))
                    : List.of(genre(GenreType.PLAY), genre(GenreType.MUSICAL)));
            em.persist(p);
            for (int c = 0; c < 3; c++) {
                em.persist(CrewInfo.builder().performance(p).name("배우" + c).castStaff(CastStaff.values()[0])
                        .role("역할").orderIndex(c).build());
            }
        }
        em.flush();
        em.clear();
        stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
    }

    @Test
    @DisplayName("공개 목록(비로그인) — SQL 2번, 차단된 장르 연결은 응답에서 빠진다")
    void list_usesTwoStatements() {
        PerformancePageRequest req = new PerformancePageRequest();
        ReflectionTestUtils.setField(req, "keyword", KEYWORD);

        ResponsePerformanceDto response = repository.getPerformances(req, null);

        assertThat(stats.getPrepareStatementCount()).isEqualTo(2);
        assertThat(response.getPerformanceListDtoList()).hasSize(10);
        assertThat(response.getHasNext()).isTrue();
        PerformanceListDto first = response.getPerformanceListDtoList().get(0);
        assertThat(first.getTitle()).isEqualTo(KEYWORD + " 0");
        assertThat(first.getGenres()).containsExactly(GenreType.PLAY);
        assertThat(first.getIsKopis()).isTrue();
        assertThat(response.getPerformanceListDtoList().get(1).getGenres())
                .containsExactly(GenreType.PLAY, GenreType.MUSICAL);
    }

    @Test
    @DisplayName("공개 목록(로그인) — 즐겨찾기를 목록 쿼리에 LEFT JOIN해 비로그인과 같은 SQL 2번")
    void loggedInList_usesTwoStatements() {
        com.yeogong.demo.member.domain.entity.Member member = com.yeogong.demo.member.domain.entity.Member.builder()
                .email("qc-list-" + java.util.UUID.randomUUID() + "@test.com").nickName("목록")
                .loginType(com.yeogong.demo.member.domain.LoginType.LOCAL)
                .memberType(com.yeogong.demo.member.domain.MemberType.AUDIENCE)
                .memberStatus(com.yeogong.demo.member.domain.MemberStatus.COMPLETE)
                .emailWhiteList(com.yeogong.demo.member.domain.EmailWhiteList.NONE).build();
        em.persist(member);
        em.flush();
        em.clear();
        stats.clear();
        PerformancePageRequest req = new PerformancePageRequest();
        ReflectionTestUtils.setField(req, "keyword", KEYWORD);

        ResponsePerformanceDto response = repository.getPerformances(req, member.getId());

        assertThat(stats.getPrepareStatementCount()).isEqualTo(2);
        assertThat(response.getPerformanceListDtoList()).hasSize(10);
        assertThat(response.getHasNext()).isTrue();
    }

    @Test
    @DisplayName("임박 목록(로그인) — SQL 2번")
    void loggedInImminent_usesTwoStatements() {
        ImminentPerformanceResponse response = repository.getImminentPerformances(0L, null, Long.MAX_VALUE);

        assertThat(stats.getPrepareStatementCount()).isEqualTo(2);
        assertThat(response.getPerformanceListDtoList()).isNotEmpty();
    }

    @Test
    @DisplayName("임박 목록(비로그인) — SQL 2번")
    void imminent_usesTwoStatements() {
        ImminentPerformanceResponse response = repository.getImminentPerformances(0L, null, null);

        assertThat(stats.getPrepareStatementCount()).isEqualTo(2);
        assertThat(response.getPerformanceListDtoList()).isNotEmpty();
        assertThat(response.getPerformanceListDtoList()).allSatisfy(dto -> assertThat(dto.getGenres()).isNotEmpty());
    }

    @Test
    @DisplayName("회원 맞춤 추천 — SQL 2번(필요한 컬럼+즐겨찾기 LEFT JOIN + 장르)")
    void memberRecommend_usesTwoStatements() {
        com.yeogong.demo.member.domain.entity.Member member = com.yeogong.demo.member.domain.entity.Member.builder()
                .email("qc-recommend-" + java.util.UUID.randomUUID() + "@test.com").nickName("추천")
                .loginType(com.yeogong.demo.member.domain.LoginType.LOCAL)
                .memberType(com.yeogong.demo.member.domain.MemberType.AUDIENCE)
                .memberStatus(com.yeogong.demo.member.domain.MemberStatus.COMPLETE)
                .emailWhiteList(com.yeogong.demo.member.domain.EmailWhiteList.NONE).build();
        member.updateGenreAndRegion(List.of(genre(GenreType.PLAY)), com.yeogong.demo.performance.dto.Region.SEOUL);
        em.persist(member);
        em.flush();
        em.clear();
        stats.clear();

        List<PerformanceListDto> result = repository.getRecommendPerformance(member);

        assertThat(stats.getPrepareStatementCount()).isEqualTo(2);
        assertThat(result).isNotEmpty().hasSizeLessThanOrEqualTo(10);
        assertThat(result).allSatisfy(dto -> assertThat(dto.getGenres()).contains(GenreType.PLAY));
    }

    @Test
    @DisplayName("비로그인 기본 추천 — SQL 2번(필요한 컬럼 + 장르)")
    void defaultRecommend_usesTwoStatements() {
        List<PerformanceListDto> result = repository.getDefaultRecommendPerformance();

        assertThat(stats.getPrepareStatementCount()).isEqualTo(2);
        assertThat(result).hasSize(3);
        assertThat(result).allSatisfy(dto -> assertThat(dto.getGenres()).contains(GenreType.PLAY));
    }

    // Genre는 다른 테스트 클래스·GenreInitializer와 공유하는 고정 카탈로그라, 무조건 persist하면
    // 같은 genre_type을 먼저 만든 쪽과 유니크 제약 충돌이 난다 — 있으면 재사용한다.
    private GenreEntity genre(GenreType type) {
        return genres.computeIfAbsent(type,
                t -> genreRepository.findByGenreType(t).orElseGet(() -> em.persist(GenreEntity.of(t))));
    }
}

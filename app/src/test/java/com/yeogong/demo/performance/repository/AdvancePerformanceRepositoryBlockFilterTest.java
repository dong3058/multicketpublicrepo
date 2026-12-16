package com.yeogong.demo.performance.repository;

import com.yeogong.demo.block.Block;
import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.repository.FavoriteRepositoryAdvance;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AdvancePerformanceRepository#getPerformances}가 {@link BlockRepositoryAdvance#notBlockedByMember}를
 * 실제로 통합했을 때 차단된 공연이 목록/추천 조회에서 빠지는지 검증한다(task.md 3번).
 *
 * <p>{@code @DataJpaTest}(Replace.NONE) 슬라이스라 Postgres만 켜져 있으면 실행 가능하다 — Redis/RabbitMQ가
 * 필요한 {@code @SpringBootTest} 기반 {@link AdvancePerformanceRepositoryFilterTest}보다 가벼운
 * 구성이다.</p>
 */
@DataJpaTest
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvancePerformanceRepository.class, FavoriteRepositoryAdvance.class, BlockRepositoryAdvance.class,
        PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("AdvancePerformanceRepository — 차단(Block) 필터 통합 검증")
class AdvancePerformanceRepositoryBlockFilterTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private AdvancePerformanceRepository advancePerformanceRepository;

    private Member member;

    @BeforeEach
    void setUp() {
        member = em.persist(Member.builder()
                .email("audience@test.com")
                .nickName("관객")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    @Test
    @DisplayName("로그인 회원이 차단한 공연은 목록 조회에서 제외된다")
    void blockedPerformance_excludedFromList() {
        Performance blocked = persistOpenRunPerformance("차단한 공연");
        Performance notBlocked = persistOpenRunPerformance("차단 안 한 공연");
        em.persist(Block.builder().member(member).performance(blocked).build());
        em.flush();
        em.clear();

        ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(), member.getId());

        assertThat(ids(result)).doesNotContain(blocked.getId());
        assertThat(ids(result)).contains(notBlocked.getId());
    }

    @Test
    @DisplayName("비로그인(memberId=null) 조회에는 차단 필터가 아예 적용되지 않는다")
    void anonymousRequest_ignoresBlockFilter() {
        Performance blocked = persistOpenRunPerformance("차단한 공연");
        em.persist(Block.builder().member(member).performance(blocked).build());
        em.flush();
        em.clear();

        ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(), null);

        assertThat(ids(result)).contains(blocked.getId());
    }

    @Test
    @DisplayName("차단을 해제(softDelete)하면 다시 목록에 나타난다")
    void unblockedPerformance_reappearsInList() {
        Performance perf = persistOpenRunPerformance("공연");
        Block block = em.persist(Block.builder().member(member).performance(perf).build());
        block.softDelete();
        em.flush();
        em.clear();

        ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(), member.getId());

        assertThat(ids(result)).contains(perf.getId());
    }

    @Test
    @DisplayName("다른 회원이 차단한 공연은 내 목록 조회에는 영향이 없다")
    void otherMembersBlock_doesNotAffectMyList() {
        Member other = em.persist(Member.builder()
                .email("other@test.com")
                .nickName("다른관객")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
        Performance perf = persistOpenRunPerformance("공연");
        em.persist(Block.builder().member(other).performance(perf).build());
        em.flush();
        em.clear();

        ResponsePerformanceDto result = advancePerformanceRepository.getPerformances(pageReq(), member.getId());

        assertThat(ids(result)).contains(perf.getId());
    }

    @Test
    @DisplayName("공연임박 목록 — 로그인 회원이 차단한 공연은 제외되고, 비로그인 조회에는 차단 필터가 적용되지 않는다")
    void imminent_excludesBlockedForMember_notForAnonymous() {
        Performance blocked = persistImminentPerformance("차단한 임박 공연");
        Performance notBlocked = persistImminentPerformance("차단 안 한 임박 공연");
        em.persist(Block.builder().member(member).performance(blocked).build());
        em.flush();
        em.clear();

        assertThat(imminentIds(member.getId())).doesNotContain(blocked.getId()).contains(notBlocked.getId());
        assertThat(imminentIds(null)).contains(blocked.getId(), notBlocked.getId());
    }

    @Test
    @DisplayName("공연임박 목록 — 삭제된 공연은 비로그인 조회에서도 제외된다")
    void imminent_excludesDeleted() {
        Performance deleted = persistImminentPerformance("삭제된 임박 공연");
        Performance alive = persistImminentPerformance("살아있는 임박 공연");
        deleted.updateDeleted();
        em.flush();
        em.clear();

        assertThat(imminentIds(null)).doesNotContain(deleted.getId()).contains(alive.getId());
    }

    @Test
    @DisplayName("공연임박 목록 — 로그인 회원이 즐겨찾기한 공연만 isFavorite=true, 비로그인은 전부 false")
    void imminent_marksFavorites_onlyForMember() {
        Performance liked = persistImminentPerformance("즐겨찾기한 임박 공연");
        Performance notLiked = persistImminentPerformance("즐겨찾기 안 한 임박 공연");
        em.persist(Favorite.builder().member(member).refId(liked.getId()).performanceType(PerformanceType.PERFORMANCE).build());
        em.flush();
        em.clear();

        var forMember = advancePerformanceRepository.getImminentPerformances(0L, null, member.getId())
                .getPerformanceListDtoList();
        var anonymous = advancePerformanceRepository.getImminentPerformances(0L, null, null)
                .getPerformanceListDtoList();

        assertThat(forMember).filteredOn(d -> d.getId().equals(liked.getId())).allMatch(PerformanceListDto::isFavorite);
        assertThat(forMember).filteredOn(d -> d.getId().equals(notLiked.getId())).noneMatch(PerformanceListDto::isFavorite);
        assertThat(anonymous).noneMatch(PerformanceListDto::isFavorite);
    }

    // ══════════════════════════════════════════════════════════════════
    //  헬퍼
    // ══════════════════════════════════════════════════════════════════

    private Performance persistImminentPerformance(String title) {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        return em.persist(Performance.builder()
                .title(title)
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .start_date(start)
                .end_date(start.plusHours(2))
                .isOpenRun(false)
                .build());
    }

    private List<Long> imminentIds(Long memberId) {
        return advancePerformanceRepository.getImminentPerformances(0L, null, memberId)
                .getPerformanceListDtoList().stream()
                .map(PerformanceListDto::getId)
                .toList();
    }

    private Performance persistOpenRunPerformance(String title) {
        // isOpenRun=true면 buildFilter()의 기본(isOpenRun 미지정) 분기에서 end_date와 무관하게
        // 항상 포함 대상이라, start_date/end_date 없이도 목록 조회 검증이 가능하다.
        Performance perf = Performance.builder()
                .title(title)
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .isOpenRun(true)
                .build();
        return em.persist(perf);
    }

    private PerformancePageRequest pageReq() {
        PerformancePageRequest req = new PerformancePageRequest();
        ReflectionTestUtils.setField(req, "cursorId", 0L);
        return req;
    }

    private List<Long> ids(ResponsePerformanceDto dto) {
        return dto.getPerformanceListDtoList().stream()
                .map(PerformanceListDto::getId)
                .toList();
    }
}

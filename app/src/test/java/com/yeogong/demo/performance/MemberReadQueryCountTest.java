package com.yeogong.demo.performance;

import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.dto.CastStaff;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.util.jwt.JwtUtility;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 창작자 공연 목록·상세와 공개 공연 상세(로그인·비로그인)가 요청 1건에 SQL을 몇 번 보내는지 실제 필터·AOP·서비스
 * 흐름(MockMvc)으로 고정한다 — k6 1·2단계 부하 테스트에서 이 경로들이 커넥션을 가장 오래 붙잡았다.
 * 첫 호출은 회원 정보 Redis 캐시·공연 상세 L1 캐시를 채우는 워밍업이라 두 번째 호출을 센다.
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("창작자 공연 목록·상세 — 요청당 SQL 개수")
class MemberReadQueryCountTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private EntityManagerFactory emf;
    @Autowired private EntityManager em;
    @Autowired private TransactionTemplate tx;
    @Autowired private JwtUtility jwtUtility;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockBean private KopisScheduler kopisScheduler;

    private Long creatorId;
    private Long performanceId;
    private String auth;
    private Statistics stats;

    @BeforeEach
    void setUp() {
        Long[] ids = tx.execute(status -> {
            Member creator = Member.builder()
                    .email("qc-" + UUID.randomUUID() + "@test.com").nickName("측정")
                    .loginType(LoginType.LOCAL).memberType(MemberType.CREATOR)
                    .memberStatus(MemberStatus.COMPLETE).emailWhiteList(EmailWhiteList.NONE).build();
            creator.completeAuthCheck();
            em.persist(creator);
            GenreEntity play = genre(GenreType.PLAY);
            GenreEntity classical = genre(GenreType.CLASSICAL);
            Long firstId = null;
            for (int i = 0; i < 12; i++) {
                LocalDateTime start = LocalDateTime.now().plusDays(1 + i);
                Performance p = Performance.builder().title("QC " + i).venue_name("극장").area("서울특별시")
                        .start_date(start).end_date(start.plusDays(30)).isOpenRun(false).member(creator)
                        .price(10000L).limitTime(30).build();
                // 비수집 장르(차단된 연결)도 창작자 본인 목록에는 그대로 보여야 한다.
                p.replaceGenres(List.of(play, classical));
                em.persist(p);
                // 시즌이 있는 공연 — 상세가 시즌 목록·시즌 최저가까지 쓰는 경로를 센다.
                PerformanceSeason season = PerformanceSeason.builder().performance(p).seasonNo(1)
                        .startDate(start).endDate(start.plusDays(30)).ticketOpenDate(start.minusDays(1)).amount(100L).build();
                em.persist(season);
                p.updateCurrentSeasonId(season.getId());
                em.persist(TicketInfo.builder().season(season).ticketType(TicketType.NORMAL).price(10000L).build());
                em.persist(Discount.builder().season(season).discountName("조기").discountType(DiscountType.values()[0])
                        .discountValue("10").build());
                for (int c = 0; c < 3; c++) {
                    em.persist(CrewInfo.builder().performance(p).name("배우" + c).castStaff(CastStaff.values()[0])
                            .role("역할").orderIndex(c).build());
                }
                for (int d = 0; d < 3; d++) {
                    em.persist(TicketDate.builder().season(season).enableDate(start.plusDays(d)).amountLeft(50L).build());
                }
                if (firstId == null) firstId = p.getId();
            }
            return new Long[]{creator.getId(), firstId};
        });
        creatorId = ids[0];
        performanceId = ids[1];
        auth = "Bearer " + jwtUtility.genAccessToken(creatorId);
        stats = emf.unwrap(SessionFactory.class).getStatistics();
    }

    @AfterEach
    void cleanup() {
        String perfIds = "SELECT id FROM performance WHERE member_id = " + creatorId;
        String seasonIds = "SELECT id FROM performance_season WHERE performance_id IN (" + perfIds + ")";
        for (String table : List.of("ticket_date", "ticket_info", "discount")) {
            jdbcTemplate.execute("DELETE FROM " + table + " WHERE season_id IN (" + seasonIds + ")");
        }
        for (String table : List.of("crew_info", "genre_association")) {
            jdbcTemplate.execute("DELETE FROM " + table + " WHERE performance_id IN (" + perfIds + ")");
        }
        jdbcTemplate.execute("UPDATE performance SET current_season_id = NULL WHERE member_id = " + creatorId);
        jdbcTemplate.execute("DELETE FROM performance_season WHERE performance_id IN (" + perfIds + ")");
        jdbcTemplate.update("DELETE FROM performance WHERE member_id = ?", creatorId);
        jdbcTemplate.update("DELETE FROM member WHERE id = ?", creatorId);
    }

    @Test
    @DisplayName("창작자 공연 목록 — SQL 2번(필요한 컬럼 + 장르), 차단된 장르 연결도 응답에 남는다")
    void creatorList_usesTwoStatements() throws Exception {
        String path = "/api/v1/creator/list/0?filter=ONGOING";
        mockMvc.perform(get(path).header("Authorization", auth));
        stats.clear();

        mockMvc.perform(get(path).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.creatorPerformanceDtoList.length()").value(10))
                .andExpect(jsonPath("$.creatorPerformanceDtoList[0].genres.length()").value(2));

        assertThat(stats.getPrepareStatementCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("창작자 공연 상세 — 공연을 두 번 읽지 않아 SQL 8번(소유권·공연·출연진·티켓종류·할인·회차 + 시즌)")
    void creatorDetail_doesNotReloadPerformance() throws Exception {
        String path = "/api/v1/creator/detail/" + performanceId;
        mockMvc.perform(get(path).header("Authorization", auth));
        stats.clear();

        mockMvc.perform(get(path).header("Authorization", auth)).andExpect(status().isOk());

        // 시즌이 있는 공연 기준 — 시즌 구조(#311) 뒤로 시즌 조회가 더해져 6번 → 8번. 줄이는 건 별도 과제.
        assertThat(stats.getPrepareStatementCount()).isEqualTo(8);
    }

    @Test
    @DisplayName("로그인 공연 상세 — 조회 로그가 DB를 쓰지 않고 즐겨찾기를 같은 쿼리에 붙이고 시즌은 캐시에서 읽어 SQL 1번")
    void loggedInPerformanceDetail_doesNotReloadMember() throws Exception {
        String path = "/api/v1/performances/" + performanceId;
        mockMvc.perform(get(path).header("Authorization", auth));
        stats.clear();

        mockMvc.perform(get(path).header("Authorization", auth)).andExpect(status().isOk());

        // 노출 확인+회차+즐겨찾기(LEFT JOIN) 1번. 시즌 목록·시즌 최저가는 첫 요청이 채운 L1 캐시에서 읽는다.
        // 조회 로그는 Redis 버퍼에만 넣고 outbox 적재는 UserLogFlushScheduler가 묶음으로 한다 — 예전에는
        // 회원 재조회·즐겨찾기 조회·outbox INSERT까지 요청 안에서 4번이었다.
        assertThat(stats.getPrepareStatementCount()).isEqualTo(1);
        assertThat(stats.getEntityLoadCount()).as("회원 엔티티 재조회 없음").isZero();
    }

    @Test
    @DisplayName("비로그인 공연 상세 — 노출 확인과 회차를 한 쿼리로 읽고 공연 정보·시즌은 캐시에서 읽어 SQL 1번")
    void anonymousPerformanceDetail_usesOneStatement() throws Exception {
        String path = "/api/v1/performances/" + performanceId;
        // 첫 호출은 공연 상세 L1 캐시(공연 정보·시즌 목록·시즌 최저가·할인)와 점검 여부 캐시를 채우는 워밍업.
        mockMvc.perform(get(path));
        stats.clear();

        mockMvc.perform(get(path)).andExpect(status().isOk());

        // 노출 확인 + 라이브 회차(즐겨찾기 조인 없음) 1번 — 예전에는 점검 필터의 점검 조회·노출 확인·회차 조회로 3번이었다
        // (k6 1단계 병목). 점검 조회는 #340이 로컬 캐시로 없앴고, 노출 확인과 회차는 #341이 한 쿼리로 합쳤다.
        // 조회 로그는 비로그인이어도 Redis 버퍼로만 가 DB를 쓰지 않는다.
        assertThat(stats.getPrepareStatementCount()).isEqualTo(1);
    }

    private GenreEntity genre(GenreType type) {
        return em.createQuery("select g from GenreEntity g where g.genreType = :t", GenreEntity.class)
                .setParameter("t", type).getResultStream().findFirst()
                .orElseGet(() -> {
                    GenreEntity g = GenreEntity.of(type);
                    em.persist(g);
                    return g;
                });
    }
}

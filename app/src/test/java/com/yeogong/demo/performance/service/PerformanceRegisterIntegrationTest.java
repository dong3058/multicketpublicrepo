package com.yeogong.demo.performance.service;

import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.repository.MemberRepository;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.CastStaff;
import com.yeogong.demo.performance.dto.request.CrewInfoRequest;
import com.yeogong.demo.performance.dto.request.PerformanceRegisterRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import com.yeogong.demo.performance.repository.CrewInfoRepository;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.repository.TicketDateRepository;
import com.yeogong.demo.ticket.repository.TicketInfoRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class PerformanceRegisterIntegrationTest {

    @Autowired private PerformanceRegisterService performanceRegisterService;
    @Autowired private PerformanceRepository      performanceRepository;
    @Autowired private CrewInfoRepository         crewInfoRepository;
    @Autowired private TicketDateRepository       ticketDateRepository;
    @Autowired private TicketInfoRepository       ticketInfoRepository;
    @Autowired private MemberRepository           memberRepository;
    @Autowired private JdbcTemplate               jdbcTemplate;

    private static final String TEST_CREATOR_EMAIL = "perf-register-integration-test@example.com";
    private Member testMember;

    @BeforeEach
    void setUpMember() {
        testMember = memberRepository.save(Member.builder()
                .email(TEST_CREATOR_EMAIL)
                .nickName("테스트크리에이터")
                .password("encoded-password")
                .memberType(MemberType.CREATOR)
                .loginType(LoginType.LOCAL)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .gender(Gender.NONE)
                .build());
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.execute("DELETE FROM ticket_date");
        jdbcTemplate.execute("DELETE FROM ticket_info");
        jdbcTemplate.execute("DELETE FROM discount");
        jdbcTemplate.execute("DELETE FROM performance_season");
        jdbcTemplate.execute("DELETE FROM crew_info");
        jdbcTemplate.execute("DELETE FROM genre_association WHERE performance_id IN (SELECT id FROM performance WHERE kopis_id IS NULL)");
        jdbcTemplate.execute("DELETE FROM performance WHERE kopis_id IS NULL");
        jdbcTemplate.execute("DELETE FROM member WHERE email = '" + TEST_CREATOR_EMAIL + "'");
    }

    // ──────────────── 엔티티 등록 검증 ────────────────

    @Test
    @DisplayName("register 호출 시 Performance, CrewInfo, TicketDate, TicketInfo 모두 DB에 저장된다")
    void register_allEntitiesPersistedToDb() {
        performanceRegisterService.register(buildRequest(2), testMember);

        Long performanceId = jdbcTemplate.queryForObject(
                "SELECT id FROM performance WHERE title = '테스트 공연'", Long.class);
        assertThat(performanceId).isNotNull();

        int crewCount = countBy("SELECT COUNT(*) FROM crew_info WHERE performance_id = ?", performanceId);
        assertThat(crewCount).isEqualTo(2);

        Long seasonAmount = jdbcTemplate.queryForObject(
                "SELECT amount FROM performance_season WHERE performance_id = ? AND season_no = 1", Long.class, performanceId);
        assertThat(seasonAmount).isEqualTo(100L);

        int dateCount = countBy("SELECT COUNT(*) FROM ticket_date WHERE season_id IN (SELECT id FROM performance_season WHERE performance_id = ?)", performanceId);
        assertThat(dateCount).isEqualTo(2);

        int infoCount = countBy("SELECT COUNT(*) FROM ticket_info WHERE season_id IN (SELECT id FROM performance_season WHERE performance_id = ?)", performanceId);
        assertThat(infoCount).isEqualTo(1);

        // 회차·티켓은 전부 1번 시즌에 묶인다.
        int seasonCount = countBy("SELECT COUNT(*) FROM performance_season WHERE performance_id = ? AND season_no = 1", performanceId);
        assertThat(seasonCount).isEqualTo(1);
        int unboundCount = jdbcTemplate.queryForObject("SELECT (SELECT COUNT(*) FROM ticket_date WHERE season_id IS NULL)"
                + " + (SELECT COUNT(*) FROM ticket_info WHERE season_id IS NULL)", Integer.class);
        assertThat(unboundCount).isZero();
    }

    @Test
    @DisplayName("Performance의 price는 ticketInfos 중 최솟값으로 설정된다")
    void register_performancePriceIsMinOfTicketInfos() {
        performanceRegisterService.register(buildRequest(0), testMember);

        Long price = jdbcTemplate.queryForObject(
                "SELECT price FROM performance WHERE title = '테스트 공연'", Long.class);
        assertThat(price).isEqualTo(50000L); // 티켓 타입은 공연당 하나라 NORMAL 가격이 곧 최솟값
    }

    @Test
    @DisplayName("request의 posterImageUrl이 performance의 poster_url로 저장된다")
    void register_posterImageUrl_persistedToPerformance() {
        PerformanceRegisterRequest request = buildRequest(0);
        ReflectionTestUtils.setField(request, "posterImageUrl", "https://cdn.example.com/poster.jpg");

        performanceRegisterService.register(request, testMember);

        String posterUrl = jdbcTemplate.queryForObject(
                "SELECT poster_url FROM performance WHERE title = '테스트 공연'", String.class);
        assertThat(posterUrl).isEqualTo("https://cdn.example.com/poster.jpg");
    }

    @Test
    @DisplayName("크루의 profileImageUrl이 crew_info의 profile_image로 저장된다")
    void register_crewProfileImageUrl_persistedToCrewInfo() {
        PerformanceRegisterRequest request = buildRequest(0);
        ReflectionTestUtils.setField(request, "crewInfos",
                List.of(buildCrewInfo("크루A", CastStaff.CAST, "https://cdn.example.com/crew.jpg")));

        performanceRegisterService.register(request, testMember);

        String profileImage = jdbcTemplate.queryForObject(
                "SELECT profile_image FROM crew_info WHERE name = '크루A'", String.class);
        assertThat(profileImage).isEqualTo("https://cdn.example.com/crew.jpg");
    }

    // ──────────────── helpers ────────────────

    private int countBy(String sql, Object... args) {
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, args);
        return count != null ? count : 0;
    }

    private PerformanceRegisterRequest buildRequest(int crewCount) {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime end = LocalDateTime.now().plusDays(30);

        PerformanceRegisterRequest request = new PerformanceRegisterRequest();
        ReflectionTestUtils.setField(request, "title", "테스트 공연");
        ReflectionTestUtils.setField(request, "venueName", "테스트 극장");
        ReflectionTestUtils.setField(request, "genres", List.of(GenreType.MUSICAL));
        ReflectionTestUtils.setField(request, "area", Area.SEOUL);
        ReflectionTestUtils.setField(request, "isOpenRun", false);
        ReflectionTestUtils.setField(request, "runTime", "120분");
        ReflectionTestUtils.setField(request, "ageLimit", 0);
        ReflectionTestUtils.setField(request, "synopsis", "테스트 시놉시스");
        ReflectionTestUtils.setField(request, "ticketLink", "http://ticket.test.com");
        ReflectionTestUtils.setField(request, "amount", 100L);
        ReflectionTestUtils.setField(request, "enableDates", List.of(start.plusDays(5), start.plusDays(10)));
        ReflectionTestUtils.setField(request, "ticketInfos", List.of(
                buildTicketInfo(TicketType.NORMAL, 50000L)));

        if (crewCount > 0) {
            List<CrewInfoRequest> crews = new ArrayList<>();
            for (int i = 0; i < crewCount; i++) {
                crews.add(buildCrewInfo("크루" + i, CastStaff.CAST, null));
            }
            ReflectionTestUtils.setField(request, "crewInfos", crews);
        }

        return request;
    }

    private TicketInfoRequest buildTicketInfo(String type, Long price) {
        TicketInfoRequest req = new TicketInfoRequest();
        ReflectionTestUtils.setField(req, "ticketType", type);
        ReflectionTestUtils.setField(req, "price", price);
        return req;
    }

    private CrewInfoRequest buildCrewInfo(String name, CastStaff castStaff, String profileImageUrl) {
        CrewInfoRequest req = new CrewInfoRequest();
        ReflectionTestUtils.setField(req, "name", name);
        ReflectionTestUtils.setField(req, "castStaff", castStaff);
        ReflectionTestUtils.setField(req, "profileImageUrl", profileImageUrl);
        return req;
    }
}

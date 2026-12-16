package com.yeogong.demo.performance.repository;

import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberRepository;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.service.KopisScheduler;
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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * getRecommendPerformance는 인증 principal의 Redis 캐시 복원 Member를 그대로 쓰고 DB에서 회원을 다시
 * 조회하지 않는다(취향을 바꾸는 모든 경로가 커밋 직후 캐시를 즉시 갱신하기 때문). DB의 회원 지역과 캐시 회원의
 * 지역을 일부러 다르게 두어, 추천이 캐시 쪽 값을 따르는지 실제 Postgres로 확인한다.
 */
@SpringBootTest
@ActiveProfiles("test")
class AdvancePerformanceRepositoryRecommendTest {

    @Autowired private AdvancePerformanceRepository advancePerformanceRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @MockBean private KopisScheduler kopisScheduler;

    private Long seoulId;
    private Long busanId;
    private Member dbMember;

    @BeforeEach
    void setUp() {
        LocalDateTime now = LocalDateTime.now();
        seoulId = performanceRepository.save(buildPerformance("추천테스트 서울 공연", "서울특별시", now)).getId();
        busanId = performanceRepository.save(buildPerformance("추천테스트 부산 공연", "부산광역시", now)).getId();

        dbMember = Member.builder()
                .email("recommend-" + UUID.randomUUID() + "@example.com")
                .nickName("추천테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        dbMember.updateGenreAndRegion(null, Region.SEOUL);
        dbMember = memberRepository.save(dbMember);
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.execute("DELETE FROM performance WHERE kopis_id IS NULL AND title LIKE '추천테스트%'");
        jdbcTemplate.update("DELETE FROM member WHERE id = ?", dbMember.getId());
    }

    @Test
    @DisplayName("캐시 회원의 지역(BUSAN)이 DB 회원의 지역(SEOUL)과 달라도 캐시 값 기준으로 추천한다")
    void recommend_usesCachedMemberRegion_notDbValue() {
        Member cached = Member.builder()
                .email(dbMember.getEmail())
                .nickName("추천테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(cached, "id", dbMember.getId());
        cached.updateGenreAndRegion(null, Region.BUSAN);

        List<PerformanceListDto> result = advancePerformanceRepository.getRecommendPerformance(cached);

        List<Long> ids = result.stream().map(PerformanceListDto::getId).toList();
        assertThat(ids).contains(busanId).doesNotContain(seoulId);
    }

    @Test
    @DisplayName("캐시 회원에 장르/지역이 모두 없으면 빈 목록을 반환한다")
    void recommend_cachedMemberWithoutPreference_returnsEmpty() {
        Member cached = Member.builder()
                .email(dbMember.getEmail())
                .nickName("추천테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(cached, "id", dbMember.getId());

        assertThat(advancePerformanceRepository.getRecommendPerformance(cached)).isEmpty();
    }

    private Performance buildPerformance(String title, String area, LocalDateTime now) {
        return Performance.builder()
                .title(title)
                .venue_name("테스트 극장")
                .start_date(now.minusDays(1))
                .end_date(now.plusDays(30))
                .area(area)
                .isOpenRun(false)
                .runTime("120분")
                .ageLimit(0)
                .price(10000L)
                .build();
    }
}

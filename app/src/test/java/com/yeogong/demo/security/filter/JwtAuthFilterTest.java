package com.yeogong.demo.security.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.TokenEnum;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * JwtAuthFilter의 본인인증(authCheck) 게이트 단위 테스트.
 *
 * <p>토큰 검증/만료·회원 상태(MemberStatus) 판정은 이미 통과했다고 가정하고
 * (jwtUtility, memberAdvanceRepository를 목킹해 그 단계를 항상 성공시킨다),
 * authCheck 값과 요청 경로 조합에 따라 필터가 통과/차단을 올바르게 가르는지만 검증한다.
 * 경로 예외 규칙 자체는 {@link JwtAuthPathPolicy}에 있으므로 그쪽 로직 변경 시 이 테스트도 함께 봐야 한다.</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class JwtAuthFilterTest {

    private static final String TOKEN = "test-token";
    private static final Long MEMBER_ID = 1L;

    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private JwtUtility jwtUtility;
    @Mock private MemberAdvanceRepository memberAdvanceRepository;
    @Mock private Claims claims;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private JwtAuthFilter filter;

    @BeforeEach
    void setUp() {
        filter = new JwtAuthFilter(redisUserInfoService, jwtUtility, memberAdvanceRepository, objectMapper);

        when(jwtUtility.getTokenFromHeader(anyString())).thenReturn(TOKEN);
        when(jwtUtility.validToken(TOKEN)).thenReturn(true);
        when(jwtUtility.isCategory(TOKEN, TokenEnum.ACCESS)).thenReturn(true);
        when(jwtUtility.isExpire(TOKEN)).thenReturn(false);
        when(jwtUtility.getClaims(TOKEN)).thenReturn(claims);
        when(claims.get("id", Long.class)).thenReturn(MEMBER_ID);
        // Redis 캐시 미스로 시작 → repository 조회 경로를 타게 한다.
        when(redisUserInfoService.getUserInfo(MEMBER_ID)).thenReturn(null);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.addHeader("Authorization", "Bearer " + TOKEN);
        return request;
    }

    private Member memberWithAuthCheck(boolean authCheck) {
        return memberWithAuthCheck(authCheck, MemberType.AUDIENCE);
    }

    private Member memberWithAuthCheck(boolean authCheck, MemberType memberType) {
        Member member = mock(Member.class);
        when(member.isDeleted()).thenReturn(false);
        when(member.getMemberStatus()).thenReturn(MemberStatus.COMPLETE);
        when(member.getAuthCheck()).thenReturn(authCheck);
        when(member.getMemberType()).thenReturn(memberType);
        when(member.getEmail()).thenReturn("member@yeogong.com");
        return member;
    }

    private void mockRepositoryReturns(Member member) {
        when(memberAdvanceRepository.findById(MEMBER_ID)).thenReturn(Optional.of(member));
    }

    @Test
    @DisplayName("관객은 본인인증 미완료여도 일반 보호 경로를 통과한다")
    void unverifiedAudience_onProtectedPath_passesThrough() throws Exception {
        mockRepositoryReturns(memberWithAuthCheck(false));
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = request("GET", "/api/v1/favorites");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }

    @Test
    @DisplayName("창작자는 본인인증 미완료 + 일반 보호 경로 — 428, 체인 미진행, SecurityContext 비어있음")
    void unverifiedCreator_onProtectedPath_isBlockedWith428() throws Exception {
        mockRepositoryReturns(memberWithAuthCheck(false, MemberType.CREATOR));
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = request("GET", "/api/v1/favorites");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verifyNoInteractions(chain);
        assertThat(response.getStatus()).isEqualTo(428);
        assertThat(response.getContentAsString()).contains("본인인증이 필요합니다");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("본인인증 완료 + 일반 보호 경로 — 통과, SecurityContext 세팅")
    void verifiedMember_onProtectedPath_passesThrough() throws Exception {
        mockRepositoryReturns(memberWithAuthCheck(true));
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = request("GET", "/api/v1/favorites");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }

    @Test
    @DisplayName("본인인증 요청/확인 경로 — 미인증이어도 통과한다 (막으면 영원히 인증 못 하는 교착 상태 방지)")
    void unverifiedMember_onAuthRequestAndCheckPaths_passesThrough() throws Exception {
        mockRepositoryReturns(memberWithAuthCheck(false));

        for (String path : List.of("/api/v1/member/auth/request", "/api/v1/member/auth/check")) {
            SecurityContextHolder.clearContext();
            FilterChain chain = mock(FilterChain.class);
            MockHttpServletRequest request = request("POST", path);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            verify(chain, times(1)).doFilter(request, response);
        }
    }

    @Test
    @DisplayName("로그인 자체가 선택인 공연 목록/상세 경로 — 본인인증 미완료여도 통과한다 " +
            "(토큰 없이도 통과하는 경로인데, 토큰을 보냈다고 더 엄격하게 막으면 안 됨)")
    void unverifiedMember_onOptionalAuthPerformancePaths_passesThrough() throws Exception {
        mockRepositoryReturns(memberWithAuthCheck(false));

        for (String path : List.of(
                "/api/v1/performances",
                "/api/v1/performances/1",
                "/api/v1/overseas/performances")) {
            SecurityContextHolder.clearContext();
            FilterChain chain = mock(FilterChain.class);
            MockHttpServletRequest request = request("GET", path);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            verify(chain, times(1)).doFilter(request, response);
        }
    }

    @Test
    @DisplayName("내 정보 조회(GET /api/member/me) — 미인증이어도 통과한다")
    void unverifiedMember_onMe_passesThrough() throws Exception {
        mockRepositoryReturns(memberWithAuthCheck(false));
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = request("GET", "/api/v1/member/me");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
    }

    @Test
    @DisplayName("회원 탈퇴(DELETE /api/v1/member) — 미인증이어도 통과하지만, 같은 경로의 PATCH(정보수정)는 막힌다")
    void unverifiedMember_memberDeletePassesButPatchIsBlocked() throws Exception {
        mockRepositoryReturns(memberWithAuthCheck(false, MemberType.CREATOR));

        FilterChain deleteChain = mock(FilterChain.class);
        MockHttpServletRequest deleteRequest = request("DELETE", "/api/v1/member");
        MockHttpServletResponse deleteResponse = new MockHttpServletResponse();
        filter.doFilter(deleteRequest, deleteResponse, deleteChain);
        verify(deleteChain, times(1)).doFilter(deleteRequest, deleteResponse);

        SecurityContextHolder.clearContext();
        FilterChain patchChain = mock(FilterChain.class);
        MockHttpServletRequest patchRequest = request("PATCH", "/api/v1/member");
        MockHttpServletResponse patchResponse = new MockHttpServletResponse();
        filter.doFilter(patchRequest, patchResponse, patchChain);

        verifyNoInteractions(patchChain);
        assertThat(patchResponse.getStatus()).isEqualTo(428);
    }

    @Test
    @DisplayName("task.md 8번 — access 만료 시 더 이상 조용히 재발급하지 않고 401 반환, 체인 미진행")
    void expiredAccessToken_returns401_doesNotSilentlyReissue() throws Exception {
        when(jwtUtility.isExpire(TOKEN)).thenReturn(true);
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = request("GET", "/api/v1/favorites");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verifyNoInteractions(chain);
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("Authorization")).isNull();
    }

    @Test
    @DisplayName("task.md 8번 — refresh 토큰을 Authorization 자리에 넣으면 category 불일치로 400")
    void nonAccessCategoryToken_returns400() throws Exception {
        when(jwtUtility.isCategory(TOKEN, com.yeogong.demo.util.jwt.TokenEnum.ACCESS)).thenReturn(false);
        FilterChain chain = mock(FilterChain.class);
        MockHttpServletRequest request = request("GET", "/api/v1/favorites");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verifyNoInteractions(chain);
        assertThat(response.getStatus()).isEqualTo(400);
    }
}

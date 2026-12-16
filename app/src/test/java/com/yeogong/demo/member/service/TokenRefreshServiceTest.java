package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.exception.RefreshTokenInvalidException;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.TokenEnum;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * task.md 8번 — refresh 기반 access 재발급({@code POST /api/member/token/refresh}) 핵심 로직 검증.
 * 회전(rotation) 없이 access만 새로 발급하는지, 그리고 각 실패 케이스가 전부
 * {@link RefreshTokenInvalidException}(401)으로 수렴하는지가 초점이다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TokenRefreshServiceTest {

    private static final String REFRESH_TOKEN = "refresh-token";
    private static final Long MEMBER_ID = 1L;
    private static final String NEW_ACCESS_TOKEN = "new-access-token";

    @Mock private JwtUtility jwtUtility;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private MemberPort memberPort;
    @Mock private Claims claims;

    private TokenRefreshService tokenRefreshService;

    @BeforeEach
    void setUp() {
        tokenRefreshService = new TokenRefreshService(jwtUtility, redisUserInfoService, memberPort);

        when(jwtUtility.validToken(REFRESH_TOKEN)).thenReturn(true);
        when(jwtUtility.isExpire(REFRESH_TOKEN)).thenReturn(false);
        when(jwtUtility.isCategory(REFRESH_TOKEN, TokenEnum.REFRESH)).thenReturn(true);
        when(jwtUtility.getClaims(REFRESH_TOKEN)).thenReturn(claims);
        when(claims.get("id", Long.class)).thenReturn(MEMBER_ID);
        when(redisUserInfoService.isActiveSession(MEMBER_ID, REFRESH_TOKEN)).thenReturn(true);
        when(jwtUtility.genAccessToken(MEMBER_ID)).thenReturn(NEW_ACCESS_TOKEN);
    }

    private Member completeMember() {
        Member member = mock(Member.class);
        when(member.isDeleted()).thenReturn(false);
        when(member.getMemberStatus()).thenReturn(MemberStatus.COMPLETE);
        return member;
    }

    @Test
    @DisplayName("정상 케이스 — 저장된 refresh와 일치하면 새 access를 발급하고 refresh는 그대로 둔다(회전 없음)")
    void reissue_success_returnsNewAccessToken_withoutRotatingRefresh() {
        Member member = completeMember();
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(member));

        String result = tokenRefreshService.reissueAccessToken(REFRESH_TOKEN);

        assertThat(result).isEqualTo(NEW_ACCESS_TOKEN);
        verify(redisUserInfoService, never()).setLoginUserInfo(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("서명/형식이 무효한 refresh 토큰이면 401(RefreshTokenInvalidException)")
    void reissue_invalidToken_throws() {
        when(jwtUtility.validToken(REFRESH_TOKEN)).thenReturn(false);

        assertThatThrownBy(() -> tokenRefreshService.reissueAccessToken(REFRESH_TOKEN))
                .isInstanceOf(RefreshTokenInvalidException.class);
    }

    @Test
    @DisplayName("만료된 refresh 토큰이면 401")
    void reissue_expiredToken_throws() {
        when(jwtUtility.isExpire(REFRESH_TOKEN)).thenReturn(true);

        assertThatThrownBy(() -> tokenRefreshService.reissueAccessToken(REFRESH_TOKEN))
                .isInstanceOf(RefreshTokenInvalidException.class);
    }

    @Test
    @DisplayName("category가 access인 토큰(즉 refresh 자리에 access를 넣음)이면 401")
    void reissue_wrongCategory_throws() {
        when(jwtUtility.isCategory(REFRESH_TOKEN, TokenEnum.REFRESH)).thenReturn(false);

        assertThatThrownBy(() -> tokenRefreshService.reissueAccessToken(REFRESH_TOKEN))
                .isInstanceOf(RefreshTokenInvalidException.class);
    }

    @Test
    @DisplayName("회원의 세션 FIFO 리스트에 해당 refresh 토큰이 없으면(로그아웃/밀려난 기기/다른 세션) 401")
    void reissue_noActiveSession_throws() {
        when(redisUserInfoService.isActiveSession(MEMBER_ID, REFRESH_TOKEN)).thenReturn(false);

        assertThatThrownBy(() -> tokenRefreshService.reissueAccessToken(REFRESH_TOKEN))
                .isInstanceOf(RefreshTokenInvalidException.class);
    }

    @Test
    @DisplayName("탈퇴한 회원이면 401")
    void reissue_deletedMember_throws() {
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> tokenRefreshService.reissueAccessToken(REFRESH_TOKEN))
                .isInstanceOf(RefreshTokenInvalidException.class);
    }

    @Test
    @DisplayName("FROZEN 등 COMPLETE가 아닌 회원이면 401")
    void reissue_nonCompleteMember_throws() {
        Member frozen = mock(Member.class);
        when(frozen.isDeleted()).thenReturn(false);
        when(frozen.getMemberStatus()).thenReturn(MemberStatus.FROZEN);
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(frozen));

        assertThatThrownBy(() -> tokenRefreshService.reissueAccessToken(REFRESH_TOKEN))
                .isInstanceOf(RefreshTokenInvalidException.class)
                .extracting(e -> ((RefreshTokenInvalidException) e).getHttpStatus())
                .isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("BANNED 회원이면 403 — JwtAuthFilter/LoginFilter의 BANNED 처리와 상태코드를 맞춘다")
    void reissue_bannedMember_throws403() {
        Member banned = mock(Member.class);
        when(banned.isDeleted()).thenReturn(false);
        when(banned.getMemberStatus()).thenReturn(MemberStatus.BANNED);
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(banned));

        assertThatThrownBy(() -> tokenRefreshService.reissueAccessToken(REFRESH_TOKEN))
                .isInstanceOf(RefreshTokenInvalidException.class)
                .extracting(e -> ((RefreshTokenInvalidException) e).getHttpStatus())
                .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN);
    }
}

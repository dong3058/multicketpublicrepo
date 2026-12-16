package com.yeogong.demo.security.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CustomUserDetailServiceTest {

    @Mock private MemberPort memberPort;
    @Mock private MailService mailService;
    @Mock private RedisUserInfoService redisUserInfoService;

    @InjectMocks private CustomUserDetailService customUserDetailService;

    private static final String EMAIL = "test@example.com";

    // ──────────────── 로그인 불가 케이스 ────────────────

    @Test
    @DisplayName("존재하지 않는 이메일로 로그인 시 RuntimeException 발생")
    void loadUserByUsername_memberNotFound_throwsRuntimeException() {
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> customUserDetailService.loadUserByUsername(EMAIL))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("존재하지 않는 회원");

        verifyNoInteractions(mailService, redisUserInfoService);
    }

    @Test
    @DisplayName("탈퇴(DELETED, 하드 삭제 전) 회원으로 로그인 시 존재하지 않는 회원으로 거부한다")
    void loadUserByUsername_deletedMember_throws() {
        Member deleted = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.DELETED);
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(deleted));

        assertThatThrownBy(() -> customUserDetailService.loadUserByUsername(EMAIL))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("존재하지 않는 회원");

        verifyNoInteractions(mailService, redisUserInfoService);
    }

    @Test
    @DisplayName("OAuth 회원이 메일 로그인 시도 시 RuntimeException 발생")
    void loadUserByUsername_oauthMember_throwsRuntimeException() {
        Member oauthMember = buildMember(EMAIL, LoginType.KAKAO, MemberStatus.COMPLETE);
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(oauthMember));

        assertThatThrownBy(() -> customUserDetailService.loadUserByUsername(EMAIL))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("존재하지 않는 회원");

        verifyNoInteractions(mailService, redisUserInfoService);
    }

    @Test
    @DisplayName("PENDING 상태 회원 로그인 시 RuntimeException 발생 (메일 미발송)")
    void loadUserByUsername_pendingMember_throwsRuntimeException() {
        Member pending = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.PENDING);
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> customUserDetailService.loadUserByUsername(EMAIL))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("아직 처리 대기중");

        verifyNoInteractions(mailService, redisUserInfoService);
    }

    @Test
    @DisplayName("정지(BANNED) 상태 회원 로그인 시 RuntimeException 발생 (메일 미발송)")
    void loadUserByUsername_bannedMember_throwsRuntimeException() {
        Member banned = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.BANNED);
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(banned));

        assertThatThrownBy(() -> customUserDetailService.loadUserByUsername(EMAIL))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("정지된 회원");

        verifyNoInteractions(mailService, redisUserInfoService);
    }

    // ──────────────── 휴면 회원 메일 인증 프로세스 ────────────────

    @Test
    @DisplayName("휴면(FROZEN) 회원 로그인 시 인증 메일 발송 후 RuntimeException 발생")
    void loadUserByUsername_frozenMember_sendsAuthMailAndThrows() {
        Member frozen = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.FROZEN);
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(frozen));

        assertThatThrownBy(() -> customUserDetailService.loadUserByUsername(EMAIL))
                .isInstanceOf(RuntimeException.class)
                .hasMessage(com.yeogong.demo.exception.MailAuthError.FROZEN_MESSAGE);

        verify(mailService).sendFrozenAuthCode(EMAIL);
        // 휴면 분기에서 이미 예외가 발생하므로 이메일 인증 플래그 조회까지 도달하지 않음
        verifyNoInteractions(redisUserInfoService);
    }

    // ──────────────── 메일 회원 로그인 메일 인증 ────────────────

    @Test
    @DisplayName("COMPLETE 메일 회원은 이메일 인증 여부와 무관하게 로그인 성공 (인증 플래그 조회 자체를 하지 않음)")
    void loadUserByUsername_completeMember_skipsEmailVerifiedCheck() {
        Member member = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.COMPLETE);
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        UserDetails result = customUserDetailService.loadUserByUsername(EMAIL);

        assertThat(result).isInstanceOf(CustomUserDetail.class);
        verify(mailService, never()).sendAuthCode(anyString(), any(EmailType.class));
        verifyNoInteractions(redisUserInfoService);
    }

    @Test
    @DisplayName("COMPLETE 메일 회원이 이메일 인증 완료 후 로그인 시 UserDetails 반환, 추가 메일 미발송")
    void loadUserByUsername_completeMember_emailVerified_returnsUserDetails_noMailSent() {
        Member member = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.COMPLETE);
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        UserDetails result = customUserDetailService.loadUserByUsername(EMAIL);

        assertThat(result).isInstanceOf(CustomUserDetail.class);
        verify(mailService, never()).sendAuthCode(anyString(), any(EmailType.class));
    }

    // ──────────────── 메일 회원 휴면 해제 후 추가 메일 인증 없음 ────────────────

    @Test
    @DisplayName("메일 회원이 휴면 해제(unFrozen) 완료 후 로그인 시 추가 메일 인증 없이 로그인 성공")
    void loadUserByUsername_afterUnfrozen_verifiedFlagAlreadySet_noAdditionalMailSent() {
        // unFrozenUser를 통해 FROZEN -> COMPLETE 로 전환된 상태이므로,
        // 이후 loadUserByUsername에서는 COMPLETE 분기를 타 이메일 인증 플래그를 조회하지 않는다.
        Member member = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.COMPLETE); // 휴면 해제 후 상태
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        UserDetails result = customUserDetailService.loadUserByUsername(EMAIL);

        assertThat(result).isInstanceOf(CustomUserDetail.class);
        // 휴면 해제 과정에서 이미 인증 처리가 완료되었으므로 추가 메일 발송 없음
        verify(mailService, never()).sendAuthCode(anyString(), any(EmailType.class));
    }

    @Test
    @DisplayName("메일 회원이 FROZEN 상태에서 인증 메일 수신 후 별도 이메일 인증(checkAndDeleteEmailVerified)은 조회하지 않는다")
    void loadUserByUsername_frozenMember_doesNotCheckVerifiedFlag() {
        Member frozen = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.FROZEN);
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(frozen));

        assertThatThrownBy(() -> customUserDetailService.loadUserByUsername(EMAIL))
                .isInstanceOf(RuntimeException.class);

        // FROZEN 분기에서 이미 예외를 던지므로 이메일 인증 플래그를 조회하지 않음
        verify(redisUserInfoService, never()).checkAndDeleteEmailVerified(anyString());
    }

    // ──────────────── helpers ────────────────

    private Member buildMember(String email, LoginType loginType, MemberStatus status) {
        Member member = Member.builder()
                .email(email)
                .nickName("테스트유저")
                .password("encoded_pw")
                .loginType(loginType)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(status)
                .build();
        ReflectionTestUtils.setField(member, "id", 1L);
        return member;
    }
}

package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.exception.MailAuthError;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.security.dtos.OAuth2Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 앱 소셜 로그인의 DB 구간({@link SocialLoginMemberService})을 검증한다 — 회원 식별/생성 규칙
 * ({@link SocialLoginMemberService#resolveMember(OAuth2Response)})은
 * {@link com.yeogong.demo.security.service.CustomOAuth2Service}(브라우저 리다이렉트 로그인)와
 * 동일한 규칙을 공유하므로 {@code CustomOAuth2ServiceTest}와 대응되는 케이스를 그대로 검증한다.
 */
@ExtendWith(MockitoExtension.class)
class SocialLoginMemberServiceTest {

    @Mock private MemberPort memberPort;
    @Mock private MailService mailService;

    private SocialLoginMemberService socialLoginMemberService;

    private static final String PROVIDER_ID = "kakao-12345";
    private static final String EMAIL = "test@example.com";

    @BeforeEach
    void setUp() {
        socialLoginMemberService = new SocialLoginMemberService(memberPort, mailService);
    }

    @Test
    @DisplayName("1차 조회(loginType+providerId)로 기존 회원을 찾으면 이메일 조회는 하지 않는다")
    void resolveMember_foundByProviderId_skipsEmailLookup() {
        Member member = buildMember(EMAIL, LoginType.KAKAO, MemberStatus.COMPLETE);
        when(memberPort.findByLoginTypeAndProviderId(LoginType.KAKAO, PROVIDER_ID))
                .thenReturn(Optional.of(member));

        Member result = socialLoginMemberService.resolveMember(profile(LoginType.KAKAO, PROVIDER_ID, EMAIL));

        assertThat(result).isSameAs(member);
        verify(memberPort, never()).findByEmail(anyString());
    }

    @Test
    @DisplayName("1차 조회에 실패하면 2차로 이메일 조회를 수행한다")
    void resolveMember_notFoundByProviderId_fallsBackToEmail() {
        Member member = buildMember(EMAIL, LoginType.KAKAO, MemberStatus.COMPLETE);
        when(memberPort.findByLoginTypeAndProviderId(LoginType.KAKAO, PROVIDER_ID))
                .thenReturn(Optional.empty());
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        Member result = socialLoginMemberService.resolveMember(profile(LoginType.KAKAO, PROVIDER_ID, EMAIL));

        assertThat(result).isSameAs(member);
        verify(memberPort).findByEmail(EMAIL);
    }

    @Test
    @DisplayName("1차·2차 모두 못 찾으면 신규 회원을 생성한다 (year/month/day/gender는 채우지 않음)")
    void resolveMember_notFoundByEither_createsNewMemberWithoutBirthOrGender() {
        when(memberPort.findByLoginTypeAndProviderId(LoginType.KAKAO, PROVIDER_ID))
                .thenReturn(Optional.empty());
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.empty());
        when(memberPort.saveMember(any())).thenAnswer(inv -> inv.getArgument(0));

        socialLoginMemberService.resolveMember(profile(LoginType.KAKAO, PROVIDER_ID, EMAIL));

        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberPort).saveMember(captor.capture());
        Member newMember = captor.getValue();
        assertThat(newMember.getEmail()).isEqualTo(EMAIL);
        assertThat(newMember.getProviderId()).isEqualTo(PROVIDER_ID);
        assertThat(newMember.getLoginType()).isEqualTo(LoginType.KAKAO);
        assertThat(newMember.getYear()).isNull();
        assertThat(newMember.getMonth()).isNull();
        assertThat(newMember.getDay()).isNull();
        assertThat(newMember.getGender()).isNull();
    }

    @Test
    @DisplayName("찾은 회원이 LOCAL 계정이면 NonMemberException")
    void resolveMember_existingLocalMember_throwsNonMemberException() {
        Member member = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.COMPLETE);
        when(memberPort.findByLoginTypeAndProviderId(LoginType.KAKAO, PROVIDER_ID))
                .thenReturn(Optional.empty());
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> socialLoginMemberService.resolveMember(profile(LoginType.KAKAO, PROVIDER_ID, EMAIL)))
                .isInstanceOf(NonMemberException.class);
    }

    @Test
    @DisplayName("이메일로 찾은 회원이 다른 소셜 제공자로 가입한 계정이면 거부하고 refresh_token도 덮어쓰지 않는다")
    void resolveAndRecordLogin_existingOtherProviderMember_throwsNonMemberException() {
        Member member = buildMember(EMAIL, LoginType.GOOGLE, MemberStatus.COMPLETE);
        member.updateProviderRefreshToken("google-token");
        when(memberPort.findByLoginTypeAndProviderId(LoginType.KAKAO, PROVIDER_ID))
                .thenReturn(Optional.empty());
        when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> socialLoginMemberService.resolveAndRecordLogin(
                profile(LoginType.KAKAO, PROVIDER_ID, EMAIL), "kakao-token"))
                .isInstanceOf(NonMemberException.class)
                .hasMessageContaining("다른 소셜 로그인");

        assertThat(member.getProviderRefreshToken()).isEqualTo("google-token");
        verify(memberPort, never()).saveMember(any());
    }

    @Test
    @DisplayName("찾은 회원이 탈퇴(DELETED, 하드 삭제 전) 상태면 복구하지 않고 거부한다")
    void resolveMember_deletedMember_throws() {
        Member member = buildMember(EMAIL, LoginType.KAKAO, MemberStatus.DELETED);
        when(memberPort.findByLoginTypeAndProviderId(LoginType.KAKAO, PROVIDER_ID))
                .thenReturn(Optional.of(member));

        assertThatThrownBy(() -> socialLoginMemberService.resolveMember(profile(LoginType.KAKAO, PROVIDER_ID, EMAIL)))
                .isInstanceOf(NonMemberException.class)
                .hasMessageContaining("탈퇴 처리 중");
    }

    @Test
    @DisplayName("찾은 회원이 FROZEN 상태면 인증메일 발송 후 MailAuthError")
    void resolveMember_frozenMember_sendsAuthMailAndThrows() {
        Member member = buildMember(EMAIL, LoginType.KAKAO, MemberStatus.FROZEN);
        when(memberPort.findByLoginTypeAndProviderId(LoginType.KAKAO, PROVIDER_ID))
                .thenReturn(Optional.of(member));

        assertThatThrownBy(() -> socialLoginMemberService.resolveMember(profile(LoginType.KAKAO, PROVIDER_ID, EMAIL)))
                .isInstanceOf(MailAuthError.class);

        verify(mailService).sendFrozenAuthCode(EMAIL);
    }

    @Test
    @DisplayName("resolveAndRecordLogin — 식별한 회원에 마지막 로그인 시각과 refresh_token을 재조회 없이 바로 반영한다")
    void resolveAndRecordLogin_updatesLastLoginAndRefreshTokenOnResolvedMember() {
        Member member = buildMember(EMAIL, LoginType.KAKAO, MemberStatus.COMPLETE);
        when(memberPort.findByLoginTypeAndProviderId(LoginType.KAKAO, PROVIDER_ID))
                .thenReturn(Optional.of(member));

        Member result = socialLoginMemberService.resolveAndRecordLogin(
                profile(LoginType.KAKAO, PROVIDER_ID, EMAIL), "provider-refresh-token");

        assertThat(result).isSameAs(member);
        assertThat(result.getLastLoginAt()).isNotNull();
        assertThat(result.getProviderRefreshToken()).isEqualTo("provider-refresh-token");
        verify(memberPort, never()).findById(any());
        verify(memberPort, never()).updateLastLoginAt(any());
        verify(memberPort, never()).updateProviderRefreshToken(any(), any());
    }

    @Test
    @DisplayName("resolveAndRecordLogin — 저장할 refresh_token이 null이면 기존 저장값을 지우지 않는다")
    void resolveAndRecordLogin_nullRefreshToken_keepsExistingValue() {
        Member member = buildMember(EMAIL, LoginType.KAKAO, MemberStatus.COMPLETE);
        member.updateProviderRefreshToken("existing-token");
        when(memberPort.findByLoginTypeAndProviderId(LoginType.KAKAO, PROVIDER_ID))
                .thenReturn(Optional.of(member));

        Member result = socialLoginMemberService.resolveAndRecordLogin(
                profile(LoginType.KAKAO, PROVIDER_ID, EMAIL), null);

        assertThat(result.getProviderRefreshToken()).isEqualTo("existing-token");
    }

    private OAuth2Response profile(LoginType provider, String providerId, String email) {
        return new TestOAuth2Response(provider, providerId, email);
    }

    private Member buildMember(String email, LoginType loginType, MemberStatus status) {
        Member member = Member.builder()
                .email(email)
                .nickName("테스트유저")
                .loginType(loginType)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(status)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(member, "id", 1L);
        return member;
    }

    private record TestOAuth2Response(LoginType provider, String providerId, String email) implements OAuth2Response {
        @Override public LoginType getProvider() { return provider; }
        @Override public String getEmail() { return email; }
        @Override public String getNickName() { return "테스트닉네임"; }
        @Override public Gender getGender() { return Gender.NONE; }
        @Override public List<Integer> getBirthInfo() { return List.of(); }
        @Override public String getProfileUrl() { return "http://profile.example/pic.png"; }
        @Override public String getProviderId() { return providerId; }
    }
}

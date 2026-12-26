package com.yeogong.demo.security.service;

import com.yeogong.demo.exception.MailAuthError;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.security.dtos.CustomOAuth2User;
import com.yeogong.demo.security.dtos.OAuth2Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.core.user.OAuth2User;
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
 * {@link CustomOAuth2Service#loadUser}는 {@code super.loadUser}가 실제 provider에 네트워크 호출을 하므로
 * 여기서는 검증하지 않는다. 대신 순수하게 회원 조회/생성 로직만 담당하는
 * {@link CustomOAuth2Service#resolveMember(OAuth2Response)}를 직접 테스트한다.
 */
@ExtendWith(MockitoExtension.class)
class CustomOAuth2ServiceTest {

    @Mock private MemberPort memberRepository;
    @Mock private MailService mailService;

    private CustomOAuth2Service customOAuth2Service;

    private static final String PROVIDER_ID = "google-sub-12345";
    private static final String EMAIL = "test@example.com";

    @BeforeEach
    void setUp() {
        customOAuth2Service = new CustomOAuth2Service(memberRepository, mailService);
    }

    @Test
    @DisplayName("1차 조회(loginType+providerId)로 기존 회원을 찾으면 이메일 조회는 하지 않는다")
    void resolveMember_foundByProviderId_skipsEmailLookup() {
        Member member = buildMember(EMAIL, LoginType.GOOGLE, MemberStatus.COMPLETE);
        when(memberRepository.findByLoginTypeAndProviderId(LoginType.GOOGLE, PROVIDER_ID))
                .thenReturn(Optional.of(member));

        OAuth2User result = customOAuth2Service.resolveMember(response(LoginType.GOOGLE, PROVIDER_ID, EMAIL));

        assertThat(result).isInstanceOf(CustomOAuth2User.class);
        assertThat(((CustomOAuth2User) result).getEmail()).isEqualTo(EMAIL);
        verify(memberRepository, never()).findByEmail(anyString());
    }

    @Test
    @DisplayName("1차 조회에 실패하면 2차로 이메일 조회를 수행한다")
    void resolveMember_notFoundByProviderId_fallsBackToEmail() {
        Member member = buildMember(EMAIL, LoginType.GOOGLE, MemberStatus.COMPLETE);
        when(memberRepository.findByLoginTypeAndProviderId(LoginType.GOOGLE, PROVIDER_ID))
                .thenReturn(Optional.empty());
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        OAuth2User result = customOAuth2Service.resolveMember(response(LoginType.GOOGLE, PROVIDER_ID, EMAIL));

        assertThat(result).isInstanceOf(CustomOAuth2User.class);
        verify(memberRepository).findByEmail(EMAIL);
    }

    @Test
    @DisplayName("1차·2차 모두 못 찾으면 신규 회원을 생성한다 (year/month/day/gender는 채우지 않음)")
    void resolveMember_notFoundByEither_createsNewMemberWithoutBirthOrGender() {
        when(memberRepository.findByLoginTypeAndProviderId(LoginType.GOOGLE, PROVIDER_ID))
                .thenReturn(Optional.empty());
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());
        when(memberRepository.saveMember(any())).thenAnswer(inv -> inv.getArgument(0));

        customOAuth2Service.resolveMember(response(LoginType.GOOGLE, PROVIDER_ID, EMAIL));

        ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
        verify(memberRepository).saveMember(captor.capture());
        Member newMember = captor.getValue();
        assertThat(newMember.getEmail()).isEqualTo(EMAIL);
        assertThat(newMember.getProviderId()).isEqualTo(PROVIDER_ID);
        assertThat(newMember.getLoginType()).isEqualTo(LoginType.GOOGLE);
        assertThat(newMember.getYear()).isNull();
        assertThat(newMember.getMonth()).isNull();
        assertThat(newMember.getDay()).isNull();
        assertThat(newMember.getGender()).isNull();
    }

    @Test
    @DisplayName("찾은 회원이 LOCAL 계정이면 NonMemberException")
    void resolveMember_existingLocalMember_throwsNonMemberException() {
        Member member = buildMember(EMAIL, LoginType.LOCAL, MemberStatus.COMPLETE);
        when(memberRepository.findByLoginTypeAndProviderId(LoginType.GOOGLE, PROVIDER_ID))
                .thenReturn(Optional.empty());
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> customOAuth2Service.resolveMember(response(LoginType.GOOGLE, PROVIDER_ID, EMAIL)))
                .isInstanceOf(NonMemberException.class);
    }

    @Test
    @DisplayName("이메일로 찾은 회원이 다른 소셜 제공자로 가입한 계정이면 거부하고 새로 만들지도 않는다")
    void resolveMember_existingOtherProviderMember_throwsNonMemberException() {
        Member member = buildMember(EMAIL, LoginType.KAKAO, MemberStatus.COMPLETE);
        when(memberRepository.findByLoginTypeAndProviderId(LoginType.GOOGLE, PROVIDER_ID))
                .thenReturn(Optional.empty());
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        assertThatThrownBy(() -> customOAuth2Service.resolveMember(response(LoginType.GOOGLE, PROVIDER_ID, EMAIL)))
                .isInstanceOf(NonMemberException.class)
                .hasMessageContaining("다른 소셜 로그인");

        verify(memberRepository, never()).saveMember(any());
    }

    @Test
    @DisplayName("찾은 회원이 탈퇴(DELETED, 하드 삭제 전) 상태면 복구하지 않고 거부한다")
    void resolveMember_deletedMember_throws() {
        Member member = buildMember(EMAIL, LoginType.GOOGLE, MemberStatus.DELETED);
        when(memberRepository.findByLoginTypeAndProviderId(LoginType.GOOGLE, PROVIDER_ID))
                .thenReturn(Optional.of(member));

        assertThatThrownBy(() -> customOAuth2Service.resolveMember(response(LoginType.GOOGLE, PROVIDER_ID, EMAIL)))
                .isInstanceOf(NonMemberException.class)
                .hasMessageContaining("탈퇴 처리 중");
    }

    @Test
    @DisplayName("찾은 회원이 FROZEN 상태면 인증메일 발송 후 MailAuthError")
    void resolveMember_frozenMember_sendsAuthMailAndThrows() {
        Member member = buildMember(EMAIL, LoginType.GOOGLE, MemberStatus.FROZEN);
        when(memberRepository.findByLoginTypeAndProviderId(LoginType.GOOGLE, PROVIDER_ID))
                .thenReturn(Optional.of(member));

        assertThatThrownBy(() -> customOAuth2Service.resolveMember(response(LoginType.GOOGLE, PROVIDER_ID, EMAIL)))
                .isInstanceOf(MailAuthError.class);

        verify(mailService).sendFrozenAuthCode(EMAIL);
    }

    private OAuth2Response response(LoginType provider, String providerId, String email) {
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

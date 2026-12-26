package com.yeogong.demo.member.domain.entity;

import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link Member#updateProviderRefreshToken(String)}의 조건부 갱신과
 * {@link Member#assertSocialLoginAllowed(LoginType)}의 제공자 비교를 검증한다 —
 * 실제 provider HTTP 호출이 필요한 부분은 이 프로젝트의 기존 관례(CustomOAuth2ServiceTest,
 * SocialAuthServiceTest)를 따라 별도 통합 검증 없이 순수 로직만 다룬다.
 */
class MemberTest {

    private Member newMember() {
        return Member.builder()
                .email("test@example.com")
                .nickName("nick")
                .loginType(LoginType.GOOGLE)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .build();
    }

    @Test
    @DisplayName("새 refresh_token이 있으면 갱신한다")
    void updateProviderRefreshToken_존재하는_값이면_갱신() {
        Member member = newMember();

        member.updateProviderRefreshToken("new-refresh-token");

        assertThat(member.getProviderRefreshToken()).isEqualTo("new-refresh-token");
    }

    @Test
    @DisplayName("null이면 기존 저장값을 덮어쓰지 않는다 — 재동의 없는 재로그인 방어")
    void updateProviderRefreshToken_null이면_유지() {
        Member member = newMember();
        member.updateProviderRefreshToken("existing-refresh-token");

        member.updateProviderRefreshToken(null);

        assertThat(member.getProviderRefreshToken()).isEqualTo("existing-refresh-token");
    }

    @Test
    @DisplayName("blank 값이면 기존 저장값을 덮어쓰지 않는다")
    void updateProviderRefreshToken_blank이면_유지() {
        Member member = newMember();
        member.updateProviderRefreshToken("existing-refresh-token");

        member.updateProviderRefreshToken("   ");

        assertThat(member.getProviderRefreshToken()).isEqualTo("existing-refresh-token");
    }

    @Test
    @DisplayName("소셜 로그인 — 가입한 제공자와 같을 때만 허용한다")
    void assertSocialLoginAllowed_가입한_제공자만_허용() {
        Member member = newMember();

        assertThatCode(() -> member.assertSocialLoginAllowed(LoginType.GOOGLE)).doesNotThrowAnyException();
        assertThatThrownBy(() -> member.assertSocialLoginAllowed(LoginType.NAVER))
                .isInstanceOf(NonMemberException.class)
                .hasMessageContaining("다른 소셜 로그인");
    }
}

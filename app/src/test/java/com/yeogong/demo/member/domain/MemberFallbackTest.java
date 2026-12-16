package com.yeogong.demo.member.domain;

import com.yeogong.demo.member.domain.entity.Member;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MemberFallbackTest {

    @Test
    @DisplayName("회원이 없으면(null) 닉네임은 기본값, 이메일은 null")
    void nullMember_returnsDefaults() {
        assertThat(MemberFallback.resolve(null)).isEmpty();
        assertThat(MemberFallback.nickName(null)).isEqualTo(MemberFallback.WITHDRAWN_NICKNAME);
        assertThat(MemberFallback.email(null)).isNull();
    }

    @Test
    @DisplayName("회원이 있으면 실제 값을 그대로 쓴다")
    void existingMember_returnsActualValues() {
        Member member = Member.builder()
                .email("member@test.com")
                .nickName("테스트회원")
                .build();

        assertThat(MemberFallback.resolve(member)).contains(member);
        assertThat(MemberFallback.nickName(member)).isEqualTo("테스트회원");
        assertThat(MemberFallback.email(member)).isEqualTo("member@test.com");
    }

    @Test
    @DisplayName("탈퇴 여부 — row가 없거나 DELETED면 탈퇴, 그 외 상태면 탈퇴 아님")
    void isWithdrawn() {
        assertThat(MemberFallback.isWithdrawn(null)).isTrue();
        assertThat(MemberFallback.isWithdrawn(Member.builder().memberStatus(MemberStatus.DELETED).build())).isTrue();
        assertThat(MemberFallback.isWithdrawn(Member.builder().memberStatus(MemberStatus.COMPLETE).build())).isFalse();
    }
}

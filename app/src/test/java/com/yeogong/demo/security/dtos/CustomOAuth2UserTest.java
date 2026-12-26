package com.yeogong.demo.security.dtos;

import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CustomOAuth2UserTest {

    @Test
    @DisplayName("getName은 회원 id다 — provider 토큰 저장 키라서 회원마다 달라야 한다")
    void getName_isMemberId() {
        assertThat(user(7L).getName()).isEqualTo("7");
        assertThat(user(8L).getName()).isEqualTo("8");
    }

    private CustomOAuth2User user(Long id) {
        Member member = Member.builder().email("m" + id + "@example.com").loginType(LoginType.GOOGLE)
                .memberType(MemberType.AUDIENCE).memberStatus(MemberStatus.COMPLETE).build();
        return CustomOAuth2User.builder().id(id).member(member).email(member.getEmail()).build();
    }
}

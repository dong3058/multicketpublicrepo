package com.yeogong.demo.member.domain.entity;

import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code Member.businessAuthCompleted}의 임시 조치(task.md, "KG이니시스 API 임시 비활성화" 항목) —
 * KG이니시스 계좌 인증 프로세스(BusinessAuthController)를 컨트롤러 단에서 막아둔 동안, creator 회원에
 * 한해 이 플래그가 항상 {@code true}로 남아 {@code @RequireBusinessAuth} 게이트(공연 등록 등)가
 * 막히지 않는지 검증한다(task.md 1번 — AUDIENCE/MASTER는 이 플래그를 쓰지 않으므로 여전히
 * {@code false}로 생성돼야 한다). 이 조치를 되돌릴 때 참고할 회귀 테스트 — KG이니시스 API가 다시
 * 열리면 {@link Member}의 생성자와 {@link Member#resetBusinessAuthCompleted()}를 원래대로 되돌리면서
 * 이 테스트도 함께 갱신해야 한다.
 */
class MemberBusinessAuthCompletedTest {

    private Member newCreator() {
        return Member.builder()
                .email("creator@example.com")
                .nickName("creator")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .build();
    }

    private Member newAudience() {
        return Member.builder()
                .email("audience@example.com")
                .nickName("audience")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .build();
    }

    @Test
    @DisplayName("신규 creator 회원은 businessAuthCompleted가 기본값 true로 생성된다")
    void newCreator_defaultsToTrue() {
        Member creator = newCreator();

        assertThat(creator.getBusinessAuthCompleted()).isTrue();
    }

    @Test
    @DisplayName("신규 audience 회원은 businessAuthCompleted가 기본값 false로 생성된다(creator 전용 플래그)")
    void newAudience_defaultsToFalse() {
        Member audience = newAudience();

        assertThat(audience.getBusinessAuthCompleted()).isFalse();
    }

    @Test
    @DisplayName("resetBusinessAuthCompleted를 호출해도 false로 되돌아가지 않는다(no-op)")
    void resetBusinessAuthCompleted_doesNotFlipToFalse() {
        Member creator = newCreator();

        creator.resetBusinessAuthCompleted();

        assertThat(creator.getBusinessAuthCompleted()).isTrue();
    }

    @Test
    @DisplayName("completeBusinessAuth 호출 후에도 여전히 true다")
    void completeBusinessAuth_staysTrue() {
        Member creator = newCreator();

        creator.completeBusinessAuth();

        assertThat(creator.getBusinessAuthCompleted()).isTrue();
    }
}

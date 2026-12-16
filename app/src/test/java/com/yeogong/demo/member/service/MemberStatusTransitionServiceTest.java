package com.yeogong.demo.member.service;

import com.yeogong.demo.config.statemachine.MemberStateMachineConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.exception.InvalidMemberStatusTransitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 실제 {@link MemberStateMachineConfig}에 정의된 상태 머신을 그대로 사용해 전이 규칙을 검증한다.
 * DB/Redis 없이 상태 머신 관련 빈만 올리는 경량 컨텍스트.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = {MemberStateMachineConfig.class, MemberStatusTransitionService.class})
class MemberStatusTransitionServiceTest {

    @Autowired
    private MemberStatusTransitionService memberStatusTransitionService;

    @ParameterizedTest(name = "{0} --({1})--> {2}")
    @MethodSource("validTransitions")
    @DisplayName("정의된 전이는 허용되고 회원 상태가 갱신된다")
    void transition_allowed(MemberStatus from, MemberEvent event, MemberStatus expected) {
        Member member = buildMember(from);

        MemberStatus result = memberStatusTransitionService.transition(member, event);

        assertThat(result).isEqualTo(expected);
        assertThat(member.getMemberStatus()).isEqualTo(expected);
    }

    static Stream<Arguments> validTransitions() {
        return Stream.of(
                Arguments.of(MemberStatus.PENDING, MemberEvent.APPROVE, MemberStatus.COMPLETE),
                Arguments.of(MemberStatus.COMPLETE, MemberEvent.FREEZE, MemberStatus.FROZEN),
                Arguments.of(MemberStatus.FROZEN, MemberEvent.UNFREEZE, MemberStatus.COMPLETE),
                Arguments.of(MemberStatus.COMPLETE, MemberEvent.BAN, MemberStatus.BANNED),
                Arguments.of(MemberStatus.FROZEN, MemberEvent.BAN, MemberStatus.BANNED),
                Arguments.of(MemberStatus.COMPLETE, MemberEvent.DELETE, MemberStatus.DELETED)
        );
    }

    @ParameterizedTest(name = "{0} --({1})--> 거부")
    @MethodSource("invalidTransitions")
    @DisplayName("정의되지 않은 전이는 예외를 던지고 회원 상태를 바꾸지 않는다")
    void transition_rejected(MemberStatus from, MemberEvent event) {
        Member member = buildMember(from);

        assertThatThrownBy(() -> memberStatusTransitionService.transition(member, event))
                .isInstanceOf(InvalidMemberStatusTransitionException.class);
        assertThat(member.getMemberStatus()).isEqualTo(from);
    }

    static Stream<Arguments> invalidTransitions() {
        return Stream.of(
                Arguments.of(MemberStatus.PENDING, MemberEvent.FREEZE),
                Arguments.of(MemberStatus.PENDING, MemberEvent.BAN),
                Arguments.of(MemberStatus.PENDING, MemberEvent.UNFREEZE),
                Arguments.of(MemberStatus.COMPLETE, MemberEvent.APPROVE),
                Arguments.of(MemberStatus.COMPLETE, MemberEvent.UNFREEZE),
                Arguments.of(MemberStatus.FROZEN, MemberEvent.APPROVE),
                Arguments.of(MemberStatus.FROZEN, MemberEvent.FREEZE),
                Arguments.of(MemberStatus.BANNED, MemberEvent.APPROVE),
                Arguments.of(MemberStatus.BANNED, MemberEvent.FREEZE),
                Arguments.of(MemberStatus.BANNED, MemberEvent.UNFREEZE),
                Arguments.of(MemberStatus.BANNED, MemberEvent.BAN),
                Arguments.of(MemberStatus.PENDING, MemberEvent.DELETE),
                Arguments.of(MemberStatus.FROZEN, MemberEvent.DELETE),
                Arguments.of(MemberStatus.BANNED, MemberEvent.DELETE),
                Arguments.of(MemberStatus.DELETED, MemberEvent.APPROVE),
                Arguments.of(MemberStatus.DELETED, MemberEvent.FREEZE),
                Arguments.of(MemberStatus.DELETED, MemberEvent.UNFREEZE),
                Arguments.of(MemberStatus.DELETED, MemberEvent.BAN),
                Arguments.of(MemberStatus.DELETED, MemberEvent.DELETE)
        );
    }

    @Test
    @DisplayName("BANNED는 종료 상태 — 어떤 이벤트도 허용되지 않는다")
    void banned_isTerminal() {
        Member member = buildMember(MemberStatus.BANNED);

        for (MemberEvent event : MemberEvent.values()) {
            assertThatThrownBy(() -> memberStatusTransitionService.transition(member, event))
                    .isInstanceOf(InvalidMemberStatusTransitionException.class);
        }
        assertThat(member.getMemberStatus()).isEqualTo(MemberStatus.BANNED);
    }

    @Test
    @DisplayName("DELETED는 하드 삭제 전 중간 상태 — 어떤 이벤트도 허용되지 않는다(재로그인 복구 없음)")
    void deleted_rejectsAllEvents() {
        Member member = buildMember(MemberStatus.DELETED);

        for (MemberEvent event : MemberEvent.values()) {
            assertThatThrownBy(() -> memberStatusTransitionService.transition(member, event))
                    .isInstanceOf(InvalidMemberStatusTransitionException.class);
        }
        assertThat(member.getMemberStatus()).isEqualTo(MemberStatus.DELETED);
    }

    private Member buildMember(MemberStatus status) {
        return Member.builder()
                .email("member@test.com")
                .nickName("테스트회원")
                .memberType(MemberType.CREATOR)
                .memberStatus(status)
                .loginType(LoginType.LOCAL)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
    }
}

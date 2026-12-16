package com.yeogong.demo.config.statemachine;

import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import org.springframework.context.annotation.Configuration;
import org.springframework.statemachine.config.EnableStateMachineFactory;
import org.springframework.statemachine.config.EnumStateMachineConfigurerAdapter;
import org.springframework.statemachine.config.builders.StateMachineStateConfigurer;
import org.springframework.statemachine.config.builders.StateMachineTransitionConfigurer;

import java.util.EnumSet;

/**
 * 회원 상태({@link MemberStatus}) 전이 규칙을 정의한다. 실제 규칙 표는
 * {@code docs/MEMBER_STATUS_FSM.md} 참고.
 *
 * <pre>
 *  PENDING  --APPROVE-->  COMPLETE
 *  COMPLETE --FREEZE-->   FROZEN
 *  FROZEN   --UNFREEZE--> COMPLETE
 *  COMPLETE --BAN-->      BANNED
 *  FROZEN   --BAN-->      BANNED
 *  COMPLETE --DELETE-->   DELETED
 * </pre>
 *
 * DELETED는 MQ 후처리가 member row를 하드 삭제하기 전까지만 거치는 상태라 나가는 전이가 없다.
 * 정의되지 않은 조합(PENDING→FROZEN/BANNED/DELETED, BANNED→그 외, DELETED→그 외 등)은 {@link org.springframework.statemachine.StateMachine#sendEvent}
 * 가 {@code false}를 반환하며 거부된다 — 호출부는 {@link com.yeogong.demo.member.service.MemberStatusTransitionService}를 통해
 * 이 거부를 예외로 변환한다.
 */
@Configuration
@EnableStateMachineFactory(name = "memberStateMachineFactory")
public class MemberStateMachineConfig extends EnumStateMachineConfigurerAdapter<MemberStatus, MemberEvent> {

    @Override
    public void configure(StateMachineStateConfigurer<MemberStatus, MemberEvent> states) throws Exception {
        states
                .withStates()
                .initial(MemberStatus.PENDING)
                .states(EnumSet.allOf(MemberStatus.class))
                .end(MemberStatus.BANNED);
    }

    @Override
    public void configure(StateMachineTransitionConfigurer<MemberStatus, MemberEvent> transitions) throws Exception {
        transitions
                .withExternal()
                    .source(MemberStatus.PENDING).target(MemberStatus.COMPLETE).event(MemberEvent.APPROVE)
                    .and()
                .withExternal()
                    .source(MemberStatus.COMPLETE).target(MemberStatus.FROZEN).event(MemberEvent.FREEZE)
                    .and()
                .withExternal()
                    .source(MemberStatus.FROZEN).target(MemberStatus.COMPLETE).event(MemberEvent.UNFREEZE)
                    .and()
                .withExternal()
                    .source(MemberStatus.COMPLETE).target(MemberStatus.BANNED).event(MemberEvent.BAN)
                    .and()
                .withExternal()
                    .source(MemberStatus.FROZEN).target(MemberStatus.BANNED).event(MemberEvent.BAN)
                    .and()
                .withExternal()
                    .source(MemberStatus.COMPLETE).target(MemberStatus.DELETED).event(MemberEvent.DELETE);
    }
}

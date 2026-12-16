package com.yeogong.demo.config.statemachine;

import com.yeogong.demo.inquiry.InquiryEvent;
import com.yeogong.demo.inquiry.InquiryStatus;
import org.springframework.context.annotation.Configuration;
import org.springframework.statemachine.config.EnableStateMachineFactory;
import org.springframework.statemachine.config.EnumStateMachineConfigurerAdapter;
import org.springframework.statemachine.config.builders.StateMachineStateConfigurer;
import org.springframework.statemachine.config.builders.StateMachineTransitionConfigurer;

import java.util.EnumSet;

/**
 * 문의 상태({@link InquiryStatus}) 전이 규칙을 정의한다. 실제 규칙 표는
 * {@code docs/INQUIRY_STATUS_FSM.md} 참고.
 *
 * <pre>
 *  PENDING --COMPLETE--> COMPLETED
 *  PENDING --REJECT-->   REJECTED
 * </pre>
 *
 * COMPLETED·REJECTED는 종료 상태다. 이미 처리된(COMPLETED/REJECTED) 문의를 다시 처리하려는 시도는
 * 여기서 거부된다 — MEMBER_STATUS 유형의 REJECT는 대상 회원 row를 삭제하는 부수효과가 있어서, 이미
 * 처리된 문의를 재처리하다가 중복 삭제 시도가 나가는 걸 막는 역할도 겸한다.
 */
@Configuration
@EnableStateMachineFactory(name = "inquiryStateMachineFactory")
public class InquiryStateMachineConfig extends EnumStateMachineConfigurerAdapter<InquiryStatus, InquiryEvent> {

    @Override
    public void configure(StateMachineStateConfigurer<InquiryStatus, InquiryEvent> states) throws Exception {
        states
                .withStates()
                .initial(InquiryStatus.PENDING)
                .states(EnumSet.allOf(InquiryStatus.class))
                .end(InquiryStatus.COMPLETED)
                .end(InquiryStatus.REJECTED);
    }

    @Override
    public void configure(StateMachineTransitionConfigurer<InquiryStatus, InquiryEvent> transitions) throws Exception {
        transitions
                .withExternal()
                    .source(InquiryStatus.PENDING).target(InquiryStatus.COMPLETED).event(InquiryEvent.COMPLETE)
                    .and()
                .withExternal()
                    .source(InquiryStatus.PENDING).target(InquiryStatus.REJECTED).event(InquiryEvent.REJECT);
    }
}

package com.yeogong.demo.inquiry.service;

import com.yeogong.demo.config.statemachine.InquiryStateMachineConfig;
import com.yeogong.demo.inquiry.Inquiry;
import com.yeogong.demo.inquiry.InquiryEvent;
import com.yeogong.demo.inquiry.InquiryStatus;
import com.yeogong.demo.inquiry.InquiryType;
import com.yeogong.demo.inquiry.exception.InvalidInquiryStatusTransitionException;
import com.yeogong.demo.member.domain.entity.Member;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 실제 {@link InquiryStateMachineConfig}에 정의된 상태 머신을 그대로 사용해 전이 규칙을 검증한다.
 * DB/Redis 없이 상태 머신 관련 빈만 올리는 경량 컨텍스트.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = {InquiryStateMachineConfig.class, InquiryStatusTransitionService.class})
class InquiryStatusTransitionServiceTest {

    @Autowired
    private InquiryStatusTransitionService inquiryStatusTransitionService;

    @ParameterizedTest(name = "{0} --({1})--> {2}")
    @MethodSource("validTransitions")
    @DisplayName("정의된 전이는 허용되고 문의 상태가 갱신된다")
    void transition_allowed(InquiryStatus from, InquiryEvent event, InquiryStatus expected) {
        Inquiry inquiry = buildInquiry(from);

        InquiryStatus result = inquiryStatusTransitionService.transition(inquiry, event);

        assertThat(result).isEqualTo(expected);
        assertThat(inquiry.getInquiryStatus()).isEqualTo(expected);
    }

    static Stream<Arguments> validTransitions() {
        return Stream.of(
                Arguments.of(InquiryStatus.PENDING, InquiryEvent.COMPLETE, InquiryStatus.COMPLETED),
                Arguments.of(InquiryStatus.PENDING, InquiryEvent.REJECT, InquiryStatus.REJECTED)
        );
    }

    @ParameterizedTest(name = "{0} --({1})--> 거부")
    @MethodSource("invalidTransitions")
    @DisplayName("이미 종료된 상태에서의 재처리는 예외를 던지고 상태를 바꾸지 않는다")
    void transition_rejected(InquiryStatus from, InquiryEvent event) {
        Inquiry inquiry = buildInquiry(from);

        assertThatThrownBy(() -> inquiryStatusTransitionService.transition(inquiry, event))
                .isInstanceOf(InvalidInquiryStatusTransitionException.class);
        assertThat(inquiry.getInquiryStatus()).isEqualTo(from);
    }

    static Stream<Arguments> invalidTransitions() {
        return Stream.of(
                Arguments.of(InquiryStatus.COMPLETED, InquiryEvent.COMPLETE),
                Arguments.of(InquiryStatus.COMPLETED, InquiryEvent.REJECT),
                Arguments.of(InquiryStatus.REJECTED, InquiryEvent.COMPLETE),
                Arguments.of(InquiryStatus.REJECTED, InquiryEvent.REJECT)
        );
    }

    private Inquiry buildInquiry(InquiryStatus status) {
        Member writer = mock(Member.class);
        Inquiry inquiry = new Inquiry(writer, "제목", "내용", InquiryType.GENERAL, null);
        if (status != InquiryStatus.PENDING) {
            ReflectionTestUtils.setField(inquiry, "inquiryStatus", status);
        }
        return inquiry;
    }
}

package com.yeogong.demo.outbox;

import com.yeogong.demo.outbox.exception.InvalidInboxEventStatusTransitionException;
import com.yeogong.demo.outbox.exception.UnsupportedInboxEventRetryException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("InboxEvent — 관리자 재실행·확인 처리 상태 가드")
class InboxEventTest {

    private InboxEvent newInboxEvent(InboxEventStatus status) {
        InboxEvent inboxEvent = new InboxEvent();
        ReflectionTestUtils.setField(inboxEvent, "status", status);
        return inboxEvent;
    }

    @ParameterizedTest
    @EnumSource(value = InboxEventStatus.class, names = {"FAILED", "RECEIVED"})
    @DisplayName("FAILED와 RECEIVED는 상태 가드를 통과한다(RECEIVED의 처리권 만료 여부는 DB 쿼리가 판단)")
    void stoppable_passes(InboxEventStatus status) {
        InboxEvent inboxEvent = newInboxEvent(status);

        assertThatCode(inboxEvent::assertRetryable).doesNotThrowAnyException();
        assertThatCode(inboxEvent::assertIgnorable).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = InboxEventStatus.class, names = {"DONE", "IGNORED"})
    @DisplayName("이미 끝난 DONE/IGNORED는 재실행·확인 처리를 거부한다")
    void finished_throws(InboxEventStatus status) {
        InboxEvent inboxEvent = newInboxEvent(status);

        assertThatThrownBy(inboxEvent::assertRetryable).isInstanceOf(UnsupportedInboxEventRetryException.class);
        assertThatThrownBy(inboxEvent::assertIgnorable).isInstanceOf(InvalidInboxEventStatusTransitionException.class);
    }
}

package com.yeogong.demo.ticket.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TicketInfo.validateType — 지금은 기본 종류(NORMAL)만 등록할 수 있다")
class TicketInfoValidateTypeTest {

    @Test
    @DisplayName("NORMAL은 통과")
    void normal_ok() {
        assertThatCode(() -> TicketInfo.validateType("NORMAL")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"VIP", "normal", " NORMAL", "일반"})
    @DisplayName("그 밖의 값은 대소문자·공백만 달라도 거부")
    void others_rejected(String ticketType) {
        assertThatThrownBy(() -> TicketInfo.validateType(ticketType))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("등록할 수 없는 티켓 종류");
    }
}

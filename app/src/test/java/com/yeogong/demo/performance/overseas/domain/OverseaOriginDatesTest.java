package com.yeogong.demo.performance.overseas.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.dto.TicketmasterEventDetail;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OverseaOriginDatesTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private OverseaOriginDates parse(String json) throws Exception {
        return OverseaOriginDates.from(objectMapper.readValue(json, TicketmasterEventDetail.class));
    }

    @Test
    @DisplayName("시간대·spanMultipleDays와 dateTime 유무를 담는다")
    void readsMetadata() throws Exception {
        OverseaOriginDates origin = parse("""
                {"dates":{"start":{"localDate":"2026-10-31","dateTime":"2026-10-31T19:30:00Z"},
                 "end":{"localDate":"2026-11-02"},"timezone":"Europe/London","spanMultipleDays":true}}
                """);

        assertThat(origin.hasStartDateTime()).isTrue();
        assertThat(origin.hasEndDateTime()).isFalse();
        assertThat(origin.timezone()).isEqualTo("Europe/London");
        assertThat(origin.spanMultipleDays()).isTrue();
    }

    @Test
    @DisplayName("빈 응답은 dateTime이 없고 메타데이터가 null이다")
    void emptyResponse() throws Exception {
        OverseaOriginDates origin = parse("{}");

        assertThat(origin.hasStartDateTime()).isFalse();
        assertThat(origin.hasEndDateTime()).isFalse();
        assertThat(origin.timezone()).isNull();
        assertThat(origin.spanMultipleDays()).isNull();
    }
}

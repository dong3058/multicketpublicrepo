package com.yeogong.demo.ticket.entity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.exception.TicketException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 회차·할인은 performance_id 없이 시즌을 거쳐 소속 공연을 정한다. */
class TicketSeasonOwnershipTest {

    private static final Long PERFORMANCE_ID = 1L;

    @Test
    @DisplayName("할인 — 시즌의 공연과 같은 공연이면 적용할 수 있다")
    void discount_samePerformance_applicable() {
        Discount discount = discount(season(PERFORMANCE_ID));

        assertThatCode(() -> discount.assertApplicableTo(PERFORMANCE_ID)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("할인 — 시즌의 공연과 다른 공연이면 거부한다")
    void discount_otherPerformance_rejected() {
        Discount discount = discount(season(2L));

        assertThatThrownBy(() -> discount.assertApplicableTo(PERFORMANCE_ID))
                .isInstanceOf(TicketException.class)
                .hasMessageContaining("해당 공연에 적용 가능한 할인이 아닙니다");
    }

    @Test
    @DisplayName("할인 — 시즌이 없으면 NPE가 아니라 적용 불가로 거부한다")
    void discount_withoutSeason_rejected() {
        Discount discount = discount(null);

        assertThatThrownBy(() -> discount.assertApplicableTo(PERFORMANCE_ID))
                .isInstanceOf(TicketException.class)
                .hasMessageContaining("해당 공연에 적용 가능한 할인이 아닙니다");
    }

    @Test
    @DisplayName("할인 — 같은 공연이어도 삭제된 할인이면 거부한다")
    void discount_deleted_rejected() {
        Discount discount = discount(season(PERFORMANCE_ID));
        discount.softDelete();

        assertThatThrownBy(() -> discount.assertApplicableTo(PERFORMANCE_ID))
                .isInstanceOf(TicketException.class)
                .hasMessageContaining("유효하지 않은 할인입니다");
    }

    @Test
    @DisplayName("회차 — getPerformance는 시즌의 공연이고, 시즌이 없으면 null이다")
    void ticketDate_performanceComesFromSeason() {
        PerformanceSeason season = season(PERFORMANCE_ID);

        assertThat(TicketDate.builder().season(season).build().getPerformance()).isSameAs(season.getPerformance());
        assertThat(TicketDate.builder().build().getPerformance()).isNull();
    }

    @Test
    @DisplayName("회차 — 파생 값인 performance는 JSON으로 직렬화되지 않는다")
    void ticketDate_performanceNotSerialized() {
        assertThat(new ObjectMapper().valueToTree(TicketDate.builder().amountLeft(1L).build()).has("performance"))
                .isFalse();
    }

    private static PerformanceSeason season(Long performanceId) {
        Performance performance = Performance.builder().title("소속 공연").build();
        ReflectionTestUtils.setField(performance, "id", performanceId);
        return SeasonFixture.first(performance);
    }

    private static Discount discount(PerformanceSeason season) {
        return Discount.builder().season(season).discountName("조기 예매")
                .discountType(DiscountType.PERCENT).discountValue("10").build();
    }
}

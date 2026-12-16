package com.yeogong.demo.kopisrest.mapper;

import com.yeogong.demo.kopisrest.dto.OrderAggregateRow;
import com.yeogong.demo.kopisrest.dto.SummaryItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("KopisSummaryItemMapper")
class KopisSummaryItemMapperTest {

    private final KopisSummaryItemMapper mapper = new KopisSummaryItemMapper();

    @Test
    @DisplayName("toSummaryItem — 집계 행의 건수·금액을 그대로 옮기고 ntssDate는 대상일로 채운다")
    void toSummaryItem_mapsCountsAndAmountsDirectly() {
        OrderAggregateRow row = new OrderAggregateRow(
                10L, "테스트 공연", "테스트 공연장", 99L, LocalDateTime.of(2026, 4, 1, 19, 0),
                3L, 1L, 90_000L, 20_000L);

        SummaryItem item = mapper.toSummaryItem(row, LocalDate.of(2026, 3, 10));

        assertThat(item.getNtssViewingCo()).isEqualTo(3L);
        assertThat(item.getCanclViewingCo()).isEqualTo(1L);
        assertThat(item.getNtssSmAmount()).isEqualTo(90_000L);
        assertThat(item.getCanclSmAmount()).isEqualTo(20_000L);
        assertThat(item.getPrfDt()).isEqualTo("2026-04-01 19:00");
        assertThat(item.getNtssDate()).isEqualTo("20260310");
        assertThat(item.getMt10Nm()).isEqualTo("테스트 공연장");
        assertThat(item.getMt20Id()).isEqualTo("P10");
        assertThat(item.getMt20Nm()).isEqualTo("테스트 공연");
    }

    @Test
    @DisplayName("toDummyItem — PDF 3.6 규칙대로 전부 0/placeholder인 더미 1건을 만든다")
    void toDummyItem_buildsAllZeroPlaceholder() {
        SummaryItem dummy = mapper.toDummyItem(LocalDate.of(2026, 3, 10));

        assertThat(dummy.getNtssViewingCo()).isZero();
        assertThat(dummy.getCanclViewingCo()).isZero();
        assertThat(dummy.getNtssSmAmount()).isZero();
        assertThat(dummy.getCanclSmAmount()).isZero();
        assertThat(dummy.getNtssDate()).isEqualTo("20260310");
    }
}

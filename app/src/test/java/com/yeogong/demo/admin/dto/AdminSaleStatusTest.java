package com.yeogong.demo.admin.dto;

import com.yeogong.demo.performance.Performance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AdminSaleStatus#of} 판정 로직 검증 — DB 없이 순수 계산만 검증하는 단위 테스트.
 * 공연 시작일·회차 일시·조회 시각(now) 세 값의 조합만으로 결정되는 순수 함수라 Spring
 * 컨텍스트가 필요 없다.
 */
@DisplayName("AdminSaleStatus.of — 판매 상태 판정")
class AdminSaleStatusTest {

    @Nested
    @DisplayName("오픈런이 아닌 공연")
    class NotOpenRun {

        @Test
        @DisplayName("now가 공연 시작일 이전이면 UPCOMING(판매예정)이다")
        void beforeStartDate_isUpcoming() {
            LocalDateTime now = LocalDateTime.of(2026, 1, 1, 0, 0);
            Performance performance = performance(now.plusDays(10), false);

            AdminSaleStatus status = AdminSaleStatus.of(performance.getStart_date(), now.plusDays(20), now);

            assertThat(status).isEqualTo(AdminSaleStatus.UPCOMING);
        }

        @Test
        @DisplayName("공연 시작일은 지났고 now가 회차 일시 이전(또는 같음)이면 ON_SALE(판매중)이다")
        void afterStartDate_beforeOrAtEnableDate_isOnSale() {
            LocalDateTime now = LocalDateTime.of(2026, 1, 10, 0, 0);
            Performance performance = performance(now.minusDays(5), false);

            AdminSaleStatus status = AdminSaleStatus.of(performance.getStart_date(), now.plusDays(1), now);

            assertThat(status).isEqualTo(AdminSaleStatus.ON_SALE);
        }

        @Test
        @DisplayName("now가 회차 일시와 정확히 같으면 아직 ON_SALE(판매중)이다 — CLOSED는 now가 지나야 시작")
        void atEnableDateExactly_isStillOnSale() {
            LocalDateTime now = LocalDateTime.of(2026, 1, 10, 19, 0);
            Performance performance = performance(now.minusDays(5), false);

            AdminSaleStatus status = AdminSaleStatus.of(performance.getStart_date(), now, now);

            assertThat(status).isEqualTo(AdminSaleStatus.ON_SALE);
        }

        @Test
        @DisplayName("now가 회차 일시 이후면 CLOSED(판매종료)다")
        void afterEnableDate_isClosed() {
            LocalDateTime now = LocalDateTime.of(2026, 1, 10, 0, 0);
            Performance performance = performance(now.minusDays(10), false);

            AdminSaleStatus status = AdminSaleStatus.of(performance.getStart_date(), now.minusDays(1), now);

            assertThat(status).isEqualTo(AdminSaleStatus.CLOSED);
        }
    }

    @Nested
    @DisplayName("오픈런 공연 — 일반 공연과 같은 규칙")
    class OpenRun {

        @Test
        @DisplayName("공연 시작일 전이면 오픈런도 UPCOMING(판매예정)이다")
        void beforeStartDate_isUpcoming() {
            LocalDateTime now = LocalDateTime.of(2026, 1, 1, 0, 0);
            Performance performance = performance(now.plusDays(10), true);

            AdminSaleStatus status = AdminSaleStatus.of(performance.getStart_date(), now.plusDays(11), now);

            assertThat(status).isEqualTo(AdminSaleStatus.UPCOMING);
        }

        @Test
        @DisplayName("회차 일시가 now 이전이면 CLOSED(판매종료)다")
        void enableDateBeforeNow_isClosed() {
            LocalDateTime now = LocalDateTime.of(2026, 1, 10, 0, 0);
            Performance performance = performance(now.minusDays(30), true);

            AdminSaleStatus status = AdminSaleStatus.of(performance.getStart_date(), now.minusDays(1), now);

            assertThat(status).isEqualTo(AdminSaleStatus.CLOSED);
        }
    }

    private Performance performance(LocalDateTime startDate, boolean isOpenRun) {
        return Performance.builder()
                .kopisId("KOPIS-" + startDate.hashCode())
                .title("테스트 공연")
                .venue_name("테스트 극장")
                .start_date(startDate)
                .end_date(startDate.plusDays(30))
                .area("서울특별시")
                .isOpenRun(isOpenRun)
                .runTime("120분")
                .ageLimit(0)
                .price(10_000L)
                .build();
    }
}

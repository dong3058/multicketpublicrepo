package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.ticket.entity.TicketDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * TicketDateDto.purchaseDisabled 계산 로직 검증.
 *
 * <pre>
 * 규칙:
 *   limitTime = null          → purchaseDisabled = false (제한 없음)
 *   now <  enableDate - N분   → purchaseDisabled = false (아직 예매 가능)
 *   now >= enableDate - N분   → purchaseDisabled = true  (마감 초과)
 * </pre>
 */
@ExtendWith(MockitoExtension.class)
class TicketDateDtoTest {

    @Nested
    @DisplayName("from(TicketDate, Integer limitTime) — purchaseDisabled 계산")
    class PurchaseDisabledCalculation {

        @Test
        @DisplayName("limitTime=null → purchaseDisabled=false (제한 없음)")
        void nullLimitTime_purchaseDisabledFalse() {
            TicketDate td = mockTicketDate(LocalDateTime.now().plusHours(2));

            TicketDateDto dto = TicketDateDto.from(td, null);

            assertThat(dto.isPurchaseDisabled()).isFalse();
        }

        @Test
        @DisplayName("limitTime=30, 공연 60분 전 → 아직 30분 여유 → purchaseDisabled=false")
        void beforeLimitTime_sufficient_purchaseDisabledFalse() {
            TicketDate td = mockTicketDate(LocalDateTime.now().plusMinutes(60));

            TicketDateDto dto = TicketDateDto.from(td, 30);

            assertThat(dto.isPurchaseDisabled()).isFalse();
        }

        @Test
        @DisplayName("limitTime=30, 공연 10분 전 → 마감 지남 → purchaseDisabled=true")
        void afterLimitTime_purchaseDisabledTrue() {
            TicketDate td = mockTicketDate(LocalDateTime.now().plusMinutes(10));

            TicketDateDto dto = TicketDateDto.from(td, 30);

            assertThat(dto.isPurchaseDisabled()).isTrue();
        }

        @Test
        @DisplayName("limitTime=30, 공연 정확히 30분 전 — 경계값 → purchaseDisabled=true")
        void exactlyAtLimitTimeBoundary_purchaseDisabledTrue() {
            // now = enableDate - 30min → !now.isBefore(now) = true
            TicketDate td = mockTicketDate(LocalDateTime.now().plusMinutes(30));

            TicketDateDto dto = TicketDateDto.from(td, 30);

            assertThat(dto.isPurchaseDisabled()).isTrue();
        }

        @Test
        @DisplayName("limitTime=0, 공연 직전 → 경계값 0분 → purchaseDisabled=true")
        void zeroLimitTime_atEnableDate_purchaseDisabledTrue() {
            // limitTime=0: enableDate - 0min = enableDate, now는 항상 enableDate보다 이전이 아님
            TicketDate td = mockTicketDate(LocalDateTime.now().minusSeconds(1));

            TicketDateDto dto = TicketDateDto.from(td, 0);

            assertThat(dto.isPurchaseDisabled()).isTrue();
        }

        @Test
        @DisplayName("limitTime=1440(24시간), 공연 25시간 전 → 아직 허용 → purchaseDisabled=false")
        void largerLimitTime_stillBeforeCutoff_purchaseDisabledFalse() {
            TicketDate td = mockTicketDate(LocalDateTime.now().plusHours(25));

            TicketDateDto dto = TicketDateDto.from(td, 1440); // 24시간 = 1440분

            assertThat(dto.isPurchaseDisabled()).isFalse();
        }

        @Test
        @DisplayName("limitTime=1440(24시간), 공연 10시간 전 → 마감 초과 → purchaseDisabled=true")
        void largerLimitTime_pastCutoff_purchaseDisabledTrue() {
            TicketDate td = mockTicketDate(LocalDateTime.now().plusHours(10));

            TicketDateDto dto = TicketDateDto.from(td, 1440);

            assertThat(dto.isPurchaseDisabled()).isTrue();
        }
    }

    @Nested
    @DisplayName("from(TicketDate) — 기본 팩토리 메서드")
    class DefaultFactory {

        @Test
        @DisplayName("기본 from(TicketDate) → purchaseDisabled=false 고정")
        void defaultFactory_purchaseDisabledAlwaysFalse() {
            TicketDate td = mockTicketDate(LocalDateTime.now().plusMinutes(1));

            TicketDateDto dto = TicketDateDto.from(td);

            assertThat(dto.isPurchaseDisabled()).isFalse();
        }

        @Test
        @DisplayName("기본 팩토리 반환값에 id, enableDate, amountLeft가 올바르게 매핑된다")
        void defaultFactory_fieldsMapped() {
            LocalDateTime enableDate = LocalDateTime.now().plusDays(3);
            TicketDate td = mockTicketDate(enableDate);

            TicketDateDto dto = TicketDateDto.from(td);

            assertThat(dto.getId()).isEqualTo(1L);
            assertThat(dto.getEnableDate()).isEqualTo(enableDate);
            assertThat(dto.getAmountLeft()).isEqualTo(100L);
        }
    }

    // ──────────────── 헬퍼 ────────────────

    private TicketDate mockTicketDate(LocalDateTime enableDate) {
        TicketDate td = mock(TicketDate.class);
        when(td.getId()).thenReturn(1L);
        when(td.getEnableDate()).thenReturn(enableDate);
        when(td.getAmountLeft()).thenReturn(100L);
        return td;
    }
}

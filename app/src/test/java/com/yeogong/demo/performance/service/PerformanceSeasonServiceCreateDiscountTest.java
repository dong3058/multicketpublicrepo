package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.port.PerformanceSeasonPort;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.request.DiscountRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.ticket.port.TicketInfoPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
// 시즌 생성(공연 등록) 시 할인 검증 — 예전 TicketAccountService.createTicketAccountsWithSeats 테스트를 옮겼다.
class PerformanceSeasonServiceCreateDiscountTest {

    // 서비스가 저장소 대신 out port에 의존하므로 port를 mock한다.
    @Mock private PerformanceSeasonPort seasonPort;
    @Mock private TicketInfoPort        ticketInfoPort;
    @Mock private TicketDatePort        ticketDatePort;
    @Mock private DiscountPort          discountPort;

    @InjectMocks private PerformanceSeasonService seasonService;

    private Performance performance;

    @BeforeEach
    void setUp() {
        performance = Performance.builder()
                .title("테스트 공연")
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(1))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(false)
                .build();
        ReflectionTestUtils.setField(performance, "id", 1L);

        when(discountPort.saveAll(anyList())).thenReturn(List.of());
        when(seasonPort.save(any(PerformanceSeason.class))).thenAnswer(inv -> {
            PerformanceSeason saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 7L);
            return saved;
        });
    }

    // ────────────────────────────────────────────────────────────────────
    //  최대 9개 제한 (task.md 3번(4→5)에 이어 9개로 상향)
    // ────────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("할인 최대 9개 제한")
    class MaxCountLimit {

        @Test
        @DisplayName("9개 등록 → 정상 저장")
        @SuppressWarnings("unchecked")
        void register_9Discounts_saved() {
            List<DiscountRequest> discounts = buildDiscountRequests(9, DiscountType.PERCENT, "10");

            seasonService.createSeason(performance, 1, null, 100L, enableDates(), ticketInfos(50_000L), discounts);

            ArgumentCaptor<List<Discount>> captor = ArgumentCaptor.forClass(List.class);
            verify(discountPort).saveAll(captor.capture());
            assertThat(captor.getValue()).hasSize(9);
        }

        @Test
        @DisplayName("10개 등록 → IllegalArgumentException")
        void register_10Discounts_throws() {
            List<DiscountRequest> discounts = buildDiscountRequests(10, DiscountType.PERCENT, "10");

            assertThatThrownBy(() ->
                    seasonService.createSeason(performance, 1, null, 100L, enableDates(), ticketInfos(50_000L), discounts))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("최대 9개");

            verify(discountPort, never()).saveAll(any());
        }

        @Test
        @DisplayName("할인 없음(null) → discountRepository 미호출")
        void register_nullDiscounts_noDiscountSave() {
            seasonService.createSeason(performance, 1, null, 100L, enableDates(), ticketInfos(50_000L), null);

            verify(discountPort, never()).saveAll(any());
        }

        @Test
        @DisplayName("할인 빈 목록 → discountRepository 미호출")
        void register_emptyDiscounts_noDiscountSave() {
            seasonService.createSeason(performance, 1, null, 100L, enableDates(), ticketInfos(50_000L), List.of());

            verify(discountPort, never()).saveAll(any());
        }
    }

    // ────────────────────────────────────────────────────────────────────
    //  PERCENT 타입 정합성
    // ────────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("PERCENT 할인 정합성")
    class PercentDiscountValidation {

        @Test
        @DisplayName("PERCENT 100 (경계값) → 정상 저장")
        void percent_100_valid() {
            List<DiscountRequest> discounts = List.of(buildDiscountRequest(DiscountType.PERCENT, "100"));

            seasonService.createSeason(performance, 1, null, 100L, enableDates(), ticketInfos(50_000L), discounts);

            verify(discountPort).saveAll(anyList());
        }

        @Test
        @DisplayName("PERCENT 101 → IllegalArgumentException")
        void percent_101_throws() {
            List<DiscountRequest> discounts = List.of(buildDiscountRequest(DiscountType.PERCENT, "101"));

            assertThatThrownBy(() ->
                    seasonService.createSeason(performance, 1, null, 100L, enableDates(), ticketInfos(50_000L), discounts))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("100을 초과");

            verify(discountPort, never()).saveAll(any());
        }
    }

    // ────────────────────────────────────────────────────────────────────
    //  FIXED 타입 정합성 — 최소 티켓 가격 기준
    // ────────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("FIXED 할인 정합성 (최소 티켓 가격 기준)")
    class FixedDiscountValidation {

        @Test
        @DisplayName("FIXED = minPrice (경계값) → 정상 저장")
        void fixed_equalToMinPrice_valid() {
            // minPrice = 30,000 (가장 낮은 티켓 가격)
            List<DiscountRequest> discounts = List.of(buildDiscountRequest(DiscountType.FIXED, "30000"));

            seasonService.createSeason(performance, 1, null, 100L, enableDates(),
                    ticketInfos(30_000L, 50_000L), discounts);

            verify(discountPort).saveAll(anyList());
        }

        @Test
        @DisplayName("FIXED < minPrice → 정상 저장")
        void fixed_belowMinPrice_valid() {
            List<DiscountRequest> discounts = List.of(buildDiscountRequest(DiscountType.FIXED, "5000"));

            seasonService.createSeason(performance, 1, null, 100L, enableDates(),
                    ticketInfos(30_000L, 50_000L), discounts);

            verify(discountPort).saveAll(anyList());
        }

        @Test
        @DisplayName("FIXED > minPrice → IllegalArgumentException")
        void fixed_exceedsMinPrice_throws() {
            // minPrice = 30,000, FIXED = 40,000 → 초과
            List<DiscountRequest> discounts = List.of(buildDiscountRequest(DiscountType.FIXED, "40000"));

            assertThatThrownBy(() ->
                    seasonService.createSeason(performance, 1, null, 100L, enableDates(),
                            ticketInfos(30_000L, 50_000L), discounts))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("최소 티켓 가격");

            verify(discountPort, never()).saveAll(any());
        }

        @Test
        @DisplayName("FIXED 유효 + PERCENT 유효 혼합 → 모두 저장")
        @SuppressWarnings("unchecked")
        void fixed_and_percent_mixed_valid() {
            List<DiscountRequest> discounts = List.of(
                    buildDiscountRequest(DiscountType.FIXED, "5000"),
                    buildDiscountRequest(DiscountType.PERCENT, "20")
            );

            seasonService.createSeason(performance, 1, null, 100L, enableDates(),
                    ticketInfos(30_000L), discounts);

            ArgumentCaptor<List<Discount>> captor = ArgumentCaptor.forClass(List.class);
            verify(discountPort).saveAll(captor.capture());
            assertThat(captor.getValue()).hasSize(2);
        }

        @Test
        @DisplayName("첫 할인 유효 + 두 번째 할인 FIXED 초과 → 두 번째에서 예외")
        void fixed_second_discount_invalid_throws() {
            List<DiscountRequest> discounts = List.of(
                    buildDiscountRequest(DiscountType.PERCENT, "10"), // OK
                    buildDiscountRequest(DiscountType.FIXED, "99999") // minPrice 30,000 초과
            );

            assertThatThrownBy(() ->
                    seasonService.createSeason(performance, 1, null, 100L, enableDates(),
                            ticketInfos(30_000L), discounts))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("최소 티켓 가격");
        }
    }

    // ────────────────────────────────────────────────────────────────────
    //  저장 내용 검증
    // ────────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("저장 내용 검증")
    class SaveContent {

        @Test
        @DisplayName("저장된 Discount에 performance, type, value가 올바르게 설정된다")
        @SuppressWarnings("unchecked")
        void savedDiscount_hasCorrectFields() {
            List<DiscountRequest> discounts = List.of(
                    buildDiscountRequest(DiscountType.PERCENT, "15")
            );

            seasonService.createSeason(performance, 1, null, 100L, enableDates(), ticketInfos(50_000L), discounts);

            ArgumentCaptor<List<Discount>> captor = ArgumentCaptor.forClass(List.class);
            verify(discountPort).saveAll(captor.capture());

            Discount saved = captor.getValue().get(0);
            assertThat(saved.getDiscountType()).isEqualTo(DiscountType.PERCENT);
            assertThat(saved.getDiscountValue()).isEqualTo("15");
            assertThat(saved.getSeason().getPerformance()).isEqualTo(performance);
        }
    }

    // ────────────────────────────────────────────────────────────────────
    //  헬퍼
    // ────────────────────────────────────────────────────────────────────

    private List<DiscountRequest> buildDiscountRequests(int count, DiscountType type, String value) {
        List<DiscountRequest> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(buildDiscountRequest(type, value));
        }
        return list;
    }

    private DiscountRequest buildDiscountRequest(DiscountType type, String value) {
        DiscountRequest req = new DiscountRequest();
        ReflectionTestUtils.setField(req, "discountName", "할인");
        ReflectionTestUtils.setField(req, "discountType", type);
        ReflectionTestUtils.setField(req, "discountValue", value);
        return req;
    }

    private List<TicketInfoRequest> ticketInfos(Long... prices) {
        List<TicketInfoRequest> infos = new ArrayList<>();
        for (Long price : prices) {
            TicketInfoRequest req = new TicketInfoRequest();
            ReflectionTestUtils.setField(req, "ticketType", TicketType.NORMAL);
            ReflectionTestUtils.setField(req, "price", price);
            infos.add(req);
        }
        return infos;
    }

    private List<LocalDateTime> enableDates() {
        return List.of(LocalDateTime.now().plusDays(5));
    }
}

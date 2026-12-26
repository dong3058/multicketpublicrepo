package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.request.DiscountRequest;
import com.yeogong.demo.performance.dto.request.DiscountUpdateRequest;
import com.yeogong.demo.performance.dto.request.TicketDateUpdateRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoUpdateRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.port.PerformanceSeasonPort;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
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
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PerformanceSeasonServiceTest {

    // 서비스가 저장소 대신 out port에 의존하므로 port를 mock한다(JDBC 벌크 INSERT도 각 port가 감싼다).
    @Mock private PerformanceSeasonPort seasonPort;
    @Mock private TicketInfoPort ticketInfoPort;
    @Mock private TicketDatePort ticketDatePort;
    @Mock private DiscountPort discountPort;
    @Mock private com.yeogong.demo.performance.port.PerformancePort performancePort;

    @InjectMocks private PerformanceSeasonService seasonService;

    private static final Long PERFORMANCE_ID = 10L;
    private static final Long SEASON_ID = 101L;

    private Performance performance;
    private PerformanceSeason season;

    @BeforeEach
    void setUp() {
        performance = Performance.builder()
                .title("테스트 공연").venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(5))
                .area(Area.SEOUL.getKoreanName()).isOpenRun(true)
                .build();
        ReflectionTestUtils.setField(performance, "id", PERFORMANCE_ID);

        season = buildSeason(SEASON_ID, 1, LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(30),
                LocalDateTime.now().plusDays(1), 100L);

        // 기본: 시즌에 minPrice 50,000원짜리 ticketInfo 존재, 주문 없음
        when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(
                List.of(buildTicketInfo(1L, 50_000L), buildTicketInfo(2L, 80_000L)));
        when(discountPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of());
        when(seasonPort.save(any(PerformanceSeason.class))).thenAnswer(inv -> {
            PerformanceSeason saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 202L);
            return saved;
        });
    }

    // ═══════════════════════════════════════════════════════════════════
    //  시즌 생성
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("createSeason")
    class CreateSeason {

        @Test
        @DisplayName("회차·티켓이 있으면 시즌 저장 후 티켓·회차를 시즌 id로 일괄 저장하고 종료일은 마지막 회차다")
        void create_withTickets_bulkInsertsBySeason() {
            List<LocalDateTime> dates = List.of(LocalDateTime.now().plusDays(6), LocalDateTime.now().plusDays(9));
            List<TicketInfoRequest> infos = List.of(new TicketInfoRequest(TicketType.NORMAL, 30_000L));

            PerformanceSeason created = seasonService.createSeason(performance, 1,
                    LocalDateTime.now().plusDays(1), 100L, dates, infos, null);

            assertThat(created.getStartDate()).isEqualTo(dates.get(0));
            assertThat(created.getEndDate()).isEqualTo(dates.get(1));
            assertThat(created.getAmount()).isEqualTo(100L);
            verify(ticketInfoPort).bulkInsert(202L, infos);
            verify(ticketDatePort).bulkInsert(202L, dates, 100L);
        }

        @Test
        @DisplayName("티켓 종류가 없으면 시즌 행만 만들고 좌석 수는 비운다(티켓 정보 없는 공연)")
        void create_withoutTickets_onlySeasonRow() {
            PerformanceSeason created = seasonService.createSeason(performance, 1,
                    LocalDateTime.now().plusDays(1), 100L,
                    List.of(LocalDateTime.now().plusDays(6)), null, null);

            assertThat(created.getAmount()).isNull();
            verifyNoInteractions(ticketInfoPort, ticketDatePort);
        }

        @Test
        @DisplayName("NORMAL이 아닌 티켓 종류가 섞이면 시즌 행도 만들지 않고 거부한다")
        void create_unsupportedTicketType_rejectedBeforeAnySave() {
            List<TicketInfoRequest> infos = List.of(
                    new TicketInfoRequest(TicketType.NORMAL, 30_000L), new TicketInfoRequest("VIP", 50_000L));

            assertThatThrownBy(() -> seasonService.createSeason(performance, 1, LocalDateTime.now().plusDays(1), 100L,
                    List.of(LocalDateTime.now().plusDays(6)), infos, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("VIP");

            verifyNoInteractions(seasonPort, ticketInfoPort, ticketDatePort);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  다음 시즌 생성 (오픈런)
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("createNextSeason")
    class CreateNextSeason {

        private final LocalDateTime now = LocalDateTime.now();

        @Test
        @DisplayName("값을 생략하면 이전 시즌의 좌석 수·티켓·할인을 이어받아 seasonNo+1 시즌을 만든다")
        void next_inheritsPreviousValues() {
            when(discountPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(
                    List.of(buildDiscount(DiscountType.PERCENT, "10")));
            LocalDateTime first = season.getEndDate().plusDays(1);
            List<LocalDateTime> dates = List.of(first, first.plusDays(7));

            PerformanceSeason next = seasonService.createNextSeason(performance, season,
                    season.getEndDate(), null, dates, null, null, now);

            assertThat(next.getSeasonNo()).isEqualTo(2);
            assertThat(next.getStartDate()).isEqualTo(first);
            assertThat(next.getAmount()).isEqualTo(100L);
            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<TicketInfoRequest>> captor = ArgumentCaptor.forClass(List.class);
            verify(ticketInfoPort).bulkInsert(eq(202L), captor.capture());
            assertThat(captor.getValue()).extracting(TicketInfoRequest::getPrice).containsExactly(50_000L, 80_000L);
            verify(discountPort).saveAll(argThat(list -> ((List<?>) list).size() == 1));
        }

        @Test
        @DisplayName("회차가 없으면 거부")
        void next_withoutDates_throws() {
            assertThatThrownBy(() -> seasonService.createNextSeason(performance, season,
                    now.plusDays(1), 100L, null, null, null, now))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("ticketDates");
        }

        @Test
        @DisplayName("예매 가능 일자(ticketOpenDate)가 없으면 거부")
        void next_withoutTicketOpenDate_throws() {
            assertThatThrownBy(() -> seasonService.createNextSeason(performance, season,
                    null, 100L, List.of(season.getEndDate().plusDays(1)), null, null, now))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("ticketOpenDate");
        }

        @Test
        @DisplayName("이전 시즌 마지막 회차 이전 날짜가 있으면 거부(시즌 겹침 금지)")
        void next_overlapsPreviousSeason_throws() {
            assertThatThrownBy(() -> seasonService.createNextSeason(performance, season,
                    now.plusDays(1), 100L, List.of(season.getEndDate().minusDays(1)), null, null, now))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("이전 시즌 마지막 회차");
        }

        @Test
        @DisplayName("예매 가능 일자가 새 시즌 첫 회차보다 늦으면 거부")
        void next_ticketOpenAfterStart_throws() {
            LocalDateTime first = season.getEndDate().plusDays(1);
            assertThatThrownBy(() -> seasonService.createNextSeason(performance, season,
                    first.plusDays(1), 100L, List.of(first), null, null, now))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("예매 가능 일자");
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  예매 전 시즌 교체 (티켓·회차·좌석 수)
    // ═══════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("applySeasonDiff — 회차 diff")
    class TicketDateDiff {

        private TicketDate existing;

        @BeforeEach
        void stubDates() {
            existing = buildTicketDate(301L, LocalDateTime.now().plusDays(10), 100L);
            when(ticketDatePort.findById(301L)).thenReturn(Optional.of(existing));
            when(ticketDatePort.findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(SEASON_ID))
                    .thenReturn(List.of(existing));
        }

        @Test
        @DisplayName("id 없는 항목은 새 회차로 추가된다(잔여 수량 = 시즌 좌석 수)")
        void newItem_added() {
            LocalDateTime date = LocalDateTime.now().plusDays(20);
            diff(null, List.of(new TicketDateUpdateRequest(null, date, false)), null, null);

            verify(ticketDatePort).save(argThat(td -> date.equals(td.getEnableDate()) && td.getAmountLeft() == 100L));
        }

        @Test
        @DisplayName("id 있는 항목은 일시가 바뀌고, 시즌 시작일·종료일이 남은 회차로 다시 계산된다")
        void existingItem_rescheduled() {
            LocalDateTime moved = LocalDateTime.now().plusDays(15);
            diff(null, List.of(new TicketDateUpdateRequest(301L, moved, false)), null, null);

            assertThat(existing.getEnableDate()).isEqualTo(moved);
            assertThat(season.getStartDate()).isEqualTo(moved);
            assertThat(season.getEndDate()).isEqualTo(moved);
        }

        @Test
        @DisplayName("deleted=true면 실제로 삭제되고, 남은 회차가 없으면 거부된다")
        void deleteLast_throws() {
            when(ticketDatePort.findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(SEASON_ID)).thenReturn(List.of());

            assertThatThrownBy(() -> diff(null, List.of(new TicketDateUpdateRequest(301L, null, true)), null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("최소 1개");
            verify(ticketDatePort).delete(existing);
        }

        @Test
        @DisplayName("다른 시즌의 회차 id면 거부된다")
        void foreignId_throws() {
            when(ticketDatePort.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> diff(null, List.of(new TicketDateUpdateRequest(999L, LocalDateTime.now().plusDays(3), false)), null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("이 시즌의 회차가 아닙니다");
        }

        @Test
        @DisplayName("과거 일시로 추가하면 거부된다")
        void pastDate_throws() {
            assertThatThrownBy(() -> diff(null, List.of(new TicketDateUpdateRequest(null, LocalDateTime.now().minusDays(1), false)), null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("현재 시각 이후");
        }

        @Test
        @DisplayName("좌석 수를 바꾸면 이미 팔린 수량은 유지한 채 잔여 수량이 다시 잡힌다")
        void amountChange_adjustsAmountLeft() {
            ReflectionTestUtils.setField(existing, "amountLeft", 70L); // 30매 판매됨
            diff(200L, null, null, null);

            assertThat(season.getAmount()).isEqualTo(200L);
            assertThat(existing.getAmountLeft()).isEqualTo(170L);
        }

        @Test
        @DisplayName("이미 팔린 수량보다 적게 좌석 수를 줄이면 거부된다")
        void amountBelowSold_throws() {
            ReflectionTestUtils.setField(existing, "amountLeft", 70L); // 30매 판매됨

            assertThatThrownBy(() -> diff(20L, null, null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("이미 예매된 수량");
        }

        @Test
        @DisplayName("모든 값이 null이면 아무것도 하지 않는다")
        void allNull_noop() {
            diff(null, null, null, null);

            verify(ticketDatePort, never()).save(any());
            verify(ticketDatePort, never()).delete(any());
        }
    }

    @Nested
    @DisplayName("applySeasonDiff — 티켓 종류 diff")
    class TicketInfoDiff {

        @BeforeEach
        void stubDates() {
            TicketDate existing = buildTicketDate(301L, LocalDateTime.now().plusDays(10), 100L);
            when(ticketDatePort.findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(SEASON_ID)).thenReturn(List.of(existing));
        }

        @Test
        @DisplayName("추가는 저장, 변경은 update, 삭제는 실제 삭제로 반영된다")
        void addUpdateDelete() {
            TicketInfo first = buildTicketInfo(1L, 50_000L);
            TicketInfo second = buildTicketInfo(2L, 80_000L);
            when(ticketInfoPort.findById(1L)).thenReturn(Optional.of(first));
            when(ticketInfoPort.findById(2L)).thenReturn(Optional.of(second));

            diff(null, null, List.of(
                    new TicketInfoUpdateRequest(null, TicketType.NORMAL, 30_000L, false),
                    new TicketInfoUpdateRequest(1L, TicketType.NORMAL, 55_000L, false),
                    new TicketInfoUpdateRequest(2L, null, null, true)), null);

            verify(ticketInfoPort).save(argThat(ti -> ti.getPrice() == 30_000L));
            assertThat(first.getPrice()).isEqualTo(55_000L);
            verify(ticketInfoPort).delete(second);
        }

        @Test
        @DisplayName("신규·변경 항목에 타입·가격이 없으면 거부된다")
        void missingFields_throws() {
            assertThatThrownBy(() -> diff(null, null, List.of(new TicketInfoUpdateRequest(null, null, 10_000L, false)), null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("ticketType");
        }

        @Test
        @DisplayName("NORMAL이 아닌 티켓 종류로는 추가도 변경도 할 수 없다")
        void unsupportedTicketType_throws() {
            TicketInfo first = buildTicketInfo(1L, 50_000L);
            when(ticketInfoPort.findById(1L)).thenReturn(Optional.of(first));

            assertThatThrownBy(() -> diff(null, null, List.of(new TicketInfoUpdateRequest(null, "VIP", 10_000L, false)), null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("VIP");
            assertThatThrownBy(() -> diff(null, null, List.of(new TicketInfoUpdateRequest(1L, "VIP", 10_000L, false)), null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("VIP");

            verify(ticketInfoPort, never()).save(any());
            assertThat(first.getTicketType()).isEqualTo(TicketType.NORMAL);
            assertThat(first.getPrice()).isEqualTo(50_000L);
        }

        @Test
        @DisplayName("반영 후 남은 티켓 종류가 없으면 거부된다")
        void noneLeft_throws() {
            TicketInfo only = buildTicketInfo(1L, 50_000L);
            when(ticketInfoPort.findById(1L)).thenReturn(Optional.of(only));
            when(ticketInfoPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of());

            assertThatThrownBy(() -> diff(null, null, List.of(new TicketInfoUpdateRequest(1L, null, null, true)), null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("최소 1개");
        }
    }

    @Nested
    @DisplayName("applySeasonDiff — 할인 diff (최대 개수·PERCENT/FIXED 정합성)")
    class DiscountDiff {

        @BeforeEach
        void stubDates() {
            TicketDate existing = buildTicketDate(301L, LocalDateTime.now().plusDays(10), 100L);
            when(ticketDatePort.findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(SEASON_ID)).thenReturn(List.of(existing));
        }

        @Test
        @DisplayName("추가는 저장, 변경은 update, 삭제는 실제 삭제로 반영된다")
        void addUpdateDelete() {
            Discount kept = buildDiscount(DiscountType.PERCENT, "10");
            Discount removed = buildDiscount(DiscountType.PERCENT, "20");
            when(discountPort.findById(11L)).thenReturn(Optional.of(kept));
            when(discountPort.findById(12L)).thenReturn(Optional.of(removed));

            diff(null, null, null, List.of(
                    new DiscountUpdateRequest(null, "신규", DiscountType.FIXED, "5000", false),
                    new DiscountUpdateRequest(11L, "학생", DiscountType.PERCENT, "15", false),
                    new DiscountUpdateRequest(12L, null, null, null, true)));

            verify(discountPort).save(argThat(d -> "신규".equals(d.getDiscountName())));
            assertThat(kept.getDiscountValue()).isEqualTo("15");
            verify(discountPort).delete(removed);
        }

        @Test
        @DisplayName("반영 후 남은 할인이 최대 개수(Discount.MAX_COUNT)를 넘으면 거부된다")
        void overMax_throws() {
            // 저장소 mock은 반영 후 상태(최대 개수 + 1개)를 돌려준다.
            List<Discount> existing = new java.util.ArrayList<>();
            for (int i = 1; i <= Discount.MAX_COUNT + 1; i++) {
                existing.add(buildDiscount(DiscountType.PERCENT, String.valueOf(i)));
            }
            when(discountPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(existing);

            assertThatThrownBy(() -> diff(null, null, null, List.of(new DiscountUpdateRequest(null, "추가", DiscountType.PERCENT, "10", false))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("최대 " + Discount.MAX_COUNT + "개");
        }

        @Test
        @DisplayName("PERCENT 101 → IllegalArgumentException")
        void percent101_throws() {
            when(discountPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(buildDiscount(DiscountType.PERCENT, "101")));

            assertThatThrownBy(() -> diff(null, null, null, List.of(new DiscountUpdateRequest(null, "할인", DiscountType.PERCENT, "101", false))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("100을 초과");
        }

        @Test
        @DisplayName("FIXED > 시즌 최저가(50,000원) → IllegalArgumentException")
        void fixedExceedsSeasonMinPrice_throws() {
            when(discountPort.findBySeasonIdAndDeletedFalse(SEASON_ID)).thenReturn(List.of(buildDiscount(DiscountType.FIXED, "50001")));

            assertThatThrownBy(() -> diff(null, null, null, List.of(new DiscountUpdateRequest(null, "할인", DiscountType.FIXED, "50001", false))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("최소 티켓 가격");
        }
    }

    private void diff(Long amount, List<TicketDateUpdateRequest> dates, List<TicketInfoUpdateRequest> infos,
                      List<DiscountUpdateRequest> discounts) {
        seasonService.applySeasonDiff(null, season, amount, dates, infos, discounts, LocalDateTime.now());
    }

    // ═══════════════════════════════════════════════════════════════════
    //  비정규화 / 대표 시즌 / 다음 시즌 조회
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("syncPerformanceSummary: 활성 시즌 id·시작일·예매 가능 일자·종료일·최저가가 활성 시즌 값이 된다")
    void sync_usesCurrentSeason() {
        PerformanceSeason second = buildSeason(SEASON_ID + 1, 2, LocalDateTime.now().plusDays(40),
                LocalDateTime.now().plusDays(70), LocalDateTime.now().plusDays(20), 150L);
        when(seasonPort.findByPerformanceIdAndDeletedFalseOrderBySeasonNoAsc(PERFORMANCE_ID))
                .thenReturn(List.of(season, second));

        seasonService.syncPerformanceSummary(performance);

        // 시즌 1이 아직 안 끝났으므로 미리 등록된 시즌 2가 아니라 시즌 1 값이 들어간다.
        assertThat(performance.getCurrentSeasonId()).isEqualTo(SEASON_ID);
        assertThat(performance.getStart_date()).isEqualTo(season.getStartDate());
        assertThat(performance.getTicketOpenDate()).isEqualTo(season.getTicketOpenDate());
        assertThat(performance.getEnd_date()).isEqualTo(season.getEndDate());
        assertThat(performance.getPrice()).isEqualTo(50_000L);
    }

    @Test
    @DisplayName("refreshCurrentSeason: 저장된 활성 시즌이 지금과 다르면 비정규화 값을 다시 맞추고, 같으면 아무것도 바꾸지 않는다")
    void refreshCurrentSeason() {
        LocalDateTime now = LocalDateTime.now();
        PerformanceSeason ended = buildSeason(SEASON_ID, 1, now.minusDays(60), now.minusDays(1), now.minusDays(70), 100L);
        PerformanceSeason next = buildSeason(SEASON_ID + 1, 2, now.plusDays(1), now.plusDays(30), now.minusDays(5), 150L);
        when(seasonPort.findByPerformanceIdAndDeletedFalseOrderBySeasonNoAsc(PERFORMANCE_ID))
                .thenReturn(List.of(ended, next));
        when(ticketInfoPort.findBySeasonIdAndDeletedFalse(next.getId()))
                .thenReturn(List.of(buildTicketInfo(3L, 40_000L)));
        performance.updateCurrentSeasonId(SEASON_ID);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(performance));

        assertThat(seasonService.refreshCurrentSeason(PERFORMANCE_ID)).isTrue();
        assertThat(performance.getCurrentSeasonId()).isEqualTo(next.getId());
        assertThat(performance.getStart_date()).isEqualTo(next.getStartDate());
        assertThat(performance.getEnd_date()).isEqualTo(next.getEndDate());
        assertThat(performance.getPrice()).isEqualTo(40_000L);

        assertThat(seasonService.refreshCurrentSeason(PERFORMANCE_ID)).isFalse();
    }

    @Test
    @DisplayName("resolveCurrent: 끝나지 않은 가장 앞 시즌, 모두 끝났으면 마지막 시즌")
    void resolveCurrent() {
        LocalDateTime now = LocalDateTime.now();
        PerformanceSeason ended = buildSeason(1L, 1, now.minusDays(30), now.minusDays(1), now.minusDays(40), 100L);
        PerformanceSeason ongoing = buildSeason(2L, 2, now.plusDays(1), now.plusDays(30), now.minusDays(1), 100L);

        assertThat(PerformanceSeasonService.resolveCurrent(List.of(ended, ongoing), now)).isSameAs(ongoing);
        assertThat(PerformanceSeasonService.resolveCurrent(List.of(ended), now)).isSameAs(ended);
        assertThat(PerformanceSeasonService.resolveCurrent(List.of(), now)).isNull();
    }

    @Test
    @DisplayName("select: seasonId 없으면 대표 시즌, 있으면 그 시즌, 다른 공연 시즌이면 404")
    void select() {
        LocalDateTime now = LocalDateTime.now();
        PerformanceSeason ended = buildSeason(1L, 1, now.minusDays(30), now.minusDays(1), now.minusDays(40), 100L);
        PerformanceSeason ongoing = buildSeason(2L, 2, now.plusDays(1), now.plusDays(30), now.minusDays(1), 100L);
        List<PerformanceSeason> seasons = List.of(ended, ongoing);

        assertThat(PerformanceSeasonService.select(seasons, null, now)).isSameAs(ongoing);
        assertThat(PerformanceSeasonService.select(seasons, 1L, now)).isSameAs(ended);
        assertThat(PerformanceSeasonService.select(List.of(), null, now)).isNull();
        assertThatThrownBy(() -> PerformanceSeasonService.select(seasons, 99L, now))
                .isInstanceOf(com.yeogong.demo.exception.ResourceNotFoundException.class);
    }

    // ── helpers ──────────────────────────────────────────────────────

    private PerformanceSeason buildSeason(Long id, int no, LocalDateTime start, LocalDateTime end,
                                          LocalDateTime ticketOpen, Long amount) {
        PerformanceSeason s = PerformanceSeason.builder()
                .performance(performance).seasonNo(no)
                .startDate(start).endDate(end).ticketOpenDate(ticketOpen).amount(amount)
                .build();
        ReflectionTestUtils.setField(s, "id", id);
        return s;
    }

    private TicketDate buildTicketDate(Long id, LocalDateTime enableDate, Long amountLeft) {
        TicketDate td = TicketDate.builder().season(season).enableDate(enableDate).amountLeft(amountLeft).build();
        ReflectionTestUtils.setField(td, "id", id);
        return td;
    }

    private TicketInfo buildTicketInfo(Long id, Long price) {
        TicketInfo info = TicketInfo.builder().season(season).ticketType(TicketType.NORMAL).price(price).build();
        ReflectionTestUtils.setField(info, "id", id);
        return info;
    }

    private Discount buildDiscount(DiscountType type, String value) {
        return Discount.builder().season(season)
                .discountName("할인").discountType(type).discountValue(value)
                .build();
    }

    private DiscountRequest discount(DiscountType type, String value) {
        return new DiscountRequest("할인", type, value);
    }
}

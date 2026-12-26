package com.yeogong.demo.ticket.service;

import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.performance.port.PerformanceSeasonPort;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.ticket.port.TicketInfoPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TicketAccountService.findCurrentSeasonAmount")
class TicketAccountServiceCurrentSeasonAmountTest {

    private static final Long SEASON_ID = 7L;

    @Mock private PerformancePort performancePort;
    @Mock private TicketInfoPort ticketInfoPort;
    @Mock private TicketDatePort ticketDatePort;
    @Mock private DiscountPort discountPort;
    @Mock private PerformanceSeasonPort seasonPort;
    @Mock private MemberService memberService;
    @Mock private OrderPort orderPort;

    @InjectMocks private TicketAccountService ticketAccountService;

    @Test
    @DisplayName("활성 시즌이 있으면 그 시즌의 좌석 수를 반환한다")
    void currentSeasonExists_returnsAmount() {
        when(seasonPort.findById(SEASON_ID)).thenReturn(Optional.of(season(120L)));

        assertThat(ticketAccountService.findCurrentSeasonAmount(performance(SEASON_ID))).isEqualTo(120L);
    }

    @Test
    @DisplayName("삭제된 시즌이어도 좌석 수를 반환한다(삭제된 공연의 관리자 상세·KOPIS 전송)")
    void deletedSeason_stillReturnsAmount() {
        PerformanceSeason season = season(80L);
        season.softDelete();
        when(seasonPort.findById(SEASON_ID)).thenReturn(Optional.of(season));

        assertThat(ticketAccountService.findCurrentSeasonAmount(performance(SEASON_ID))).isEqualTo(80L);
    }

    @Test
    @DisplayName("티켓 정보가 없는 시즌(좌석 수 null)이면 null")
    void seasonWithoutAmount_returnsNull() {
        when(seasonPort.findById(SEASON_ID)).thenReturn(Optional.of(season(null)));

        assertThat(ticketAccountService.findCurrentSeasonAmount(performance(SEASON_ID))).isNull();
    }

    @Test
    @DisplayName("저장된 활성 시즌 id의 행이 없으면 null")
    void seasonRowMissing_returnsNull() {
        when(seasonPort.findById(SEASON_ID)).thenReturn(Optional.empty());

        assertThat(ticketAccountService.findCurrentSeasonAmount(performance(SEASON_ID))).isNull();
    }

    @Test
    @DisplayName("currentSeasonId가 null인 공연(KOPIS 등)은 시즌을 조회하지 않고 null")
    void noCurrentSeasonId_returnsNullWithoutQuery() {
        assertThat(ticketAccountService.findCurrentSeasonAmount(performance(null))).isNull();

        verifyNoInteractions(seasonPort);
    }

    @Test
    @DisplayName("공연이 null이면 시즌을 조회하지 않고 null")
    void nullPerformance_returnsNullWithoutQuery() {
        assertThat(ticketAccountService.findCurrentSeasonAmount(null)).isNull();

        verifyNoInteractions(seasonPort);
    }

    private Performance performance(Long currentSeasonId) {
        Performance performance = Performance.builder()
                .title("테스트 공연").venue_name("테스트 극장").area("서울특별시").build();
        if (currentSeasonId != null) performance.updateCurrentSeasonId(currentSeasonId);
        return performance;
    }

    private PerformanceSeason season(Long amount) {
        return PerformanceSeason.builder().seasonNo(1).amount(amount).build();
    }
}

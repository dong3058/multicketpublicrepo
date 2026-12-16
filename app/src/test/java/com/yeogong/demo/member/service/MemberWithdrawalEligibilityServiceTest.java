package com.yeogong.demo.member.service;

import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.exception.WithdrawalNotAllowedException;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.WithdrawalBlockReason;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.WithdrawalEligibilityResponse;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemberWithdrawalEligibilityServiceTest {

    private static final Long MEMBER_ID = 1L;
    private static final LocalDateTime LAST_DATE = LocalDate.now().plusDays(10).atTime(19, 30);
    private static final LocalDate DAY_AFTER_LAST = LAST_DATE.toLocalDate().plusDays(1);

    @Mock private OrderPort orderPort;
    @Mock private TicketDatePort ticketDatePort;
    @InjectMocks private MemberWithdrawalEligibilityService service;

    @Test
    @DisplayName("관객 — 막힌 사유가 없으면 탈퇴 가능이고 창작자용 조회는 하지 않는다")
    void audience_noReason_withdrawable() {
        stubMyTickets(Optional.empty());

        WithdrawalEligibilityResponse result = service.check(member(MemberType.AUDIENCE));

        assertThat(result.withdrawable()).isTrue();
        assertThat(result.availableFrom()).isNull();
        assertThat(result.reasons()).isEmpty();
        verify(ticketDatePort, never()).findLastBookableEnableDateByCreatorId(any(), any());
        verify(orderPort, never()).findLastEnableDateByCreatorId(any(), any(), any());
    }

    @Test
    @DisplayName("관람 예정 티켓이 있으면 막고, 마지막 관람일 다음 날을 탈퇴 가능일로 안내한다")
    void upcomingTicket_blockedUntilDayAfterLastViewing() {
        stubMyTickets(Optional.of(LAST_DATE));

        WithdrawalEligibilityResponse result = service.check(member(MemberType.AUDIENCE));

        assertThat(result.withdrawable()).isFalse();
        assertThat(result.availableFrom()).isEqualTo(DAY_AFTER_LAST);
        assertThat(result.reasons()).singleElement().satisfies(reason -> {
            assertThat(reason.code()).isEqualTo(WithdrawalBlockReason.UPCOMING_TICKET);
            assertThat(reason.availableFrom()).isEqualTo(DAY_AFTER_LAST);
            assertThat(reason.message()).contains("관람 예정인 티켓이 있어 탈퇴할 수 없습니다")
                    .contains(DAY_AFTER_LAST.getYear() + "년 " + DAY_AFTER_LAST.getMonthValue() + "월 "
                            + DAY_AFTER_LAST.getDayOfMonth() + "일부터");
        });
    }

    @Test
    @DisplayName("관람 예정 티켓은 오늘 0시 이후 관람분(당일 포함)으로 조회한다")
    void upcomingTicket_queriesFromStartOfToday() {
        stubMyTickets(Optional.empty());

        service.check(member(MemberType.AUDIENCE));

        verify(orderPort).findLastEnableDateByMemberId(
                MEMBER_ID, TicketOrderStatus.SUCCESS, LocalDate.now().atStartOfDay());
    }

    @Test
    @DisplayName("창작자 — 판매 중인 공연(오픈런 포함)이 있으면 마지막 회차 다음 날을 탈퇴 가능일로 안내한다")
    void creator_onSalePerformance_blockedUntilDayAfterLastSchedule() {
        stubMyTickets(Optional.empty());
        when(ticketDatePort.findLastBookableEnableDateByCreatorId(eq(MEMBER_ID), any()))
                .thenReturn(Optional.of(LAST_DATE));
        stubAudienceReservations(Optional.empty());

        WithdrawalEligibilityResponse result = service.check(member(MemberType.CREATOR));

        assertThat(result.withdrawable()).isFalse();
        assertThat(result.availableFrom()).isEqualTo(DAY_AFTER_LAST);
        assertThat(result.reasons()).extracting(WithdrawalEligibilityResponse.BlockReason::code)
                .containsExactly(WithdrawalBlockReason.ON_SALE_PERFORMANCE);
    }

    @Test
    @DisplayName("창작자 — 판매는 끝났어도 관람일이 남은 관객 예매가 있으면 막는다")
    void creator_upcomingAudienceReservation_blocked() {
        stubMyTickets(Optional.empty());
        when(ticketDatePort.findLastBookableEnableDateByCreatorId(eq(MEMBER_ID), any())).thenReturn(Optional.empty());
        stubAudienceReservations(Optional.of(LAST_DATE));

        WithdrawalEligibilityResponse result = service.check(member(MemberType.CREATOR));

        assertThat(result.reasons()).extracting(WithdrawalEligibilityResponse.BlockReason::code)
                .containsExactly(WithdrawalBlockReason.UPCOMING_AUDIENCE_RESERVATION);
        assertThat(result.availableFrom()).isEqualTo(DAY_AFTER_LAST);
    }

    @Test
    @DisplayName("사유가 여러 개면 가장 늦게 풀리는 날짜가 전체 탈퇴 가능일이다")
    void multipleReasons_latestDateWins() {
        LocalDateTime later = LAST_DATE.plusDays(20);
        stubMyTickets(Optional.of(LAST_DATE));
        when(ticketDatePort.findLastBookableEnableDateByCreatorId(eq(MEMBER_ID), any())).thenReturn(Optional.empty());
        stubAudienceReservations(Optional.of(later));

        WithdrawalEligibilityResponse result = service.check(member(MemberType.CREATOR));

        assertThat(result.reasons()).hasSize(2);
        assertThat(result.availableFrom()).isEqualTo(later.toLocalDate().plusDays(1));
    }

    @Test
    @DisplayName("assertWithdrawable — 막힌 사유가 있으면 사유와 탈퇴 가능일을 실은 예외를 던진다")
    void assertWithdrawable_blocked_throwsWithEligibility() {
        stubMyTickets(Optional.of(LAST_DATE));

        assertThatThrownBy(() -> service.assertWithdrawable(member(MemberType.AUDIENCE)))
                .isInstanceOf(WithdrawalNotAllowedException.class)
                .hasMessageContaining("관람 예정인 티켓이 있어 탈퇴할 수 없습니다")
                .satisfies(e -> assertThat(((WithdrawalEligibilityResponse) ((WithdrawalNotAllowedException) e).getEligibility()).availableFrom())
                        .isEqualTo(DAY_AFTER_LAST));
    }

    @Test
    @DisplayName("assertWithdrawable — 막힌 사유가 없으면 통과한다")
    void assertWithdrawable_noReason_passes() {
        stubMyTickets(Optional.empty());

        assertThatCode(() -> service.assertWithdrawable(member(MemberType.AUDIENCE))).doesNotThrowAnyException();
    }

    private void stubMyTickets(Optional<LocalDateTime> last) {
        when(orderPort.findLastEnableDateByMemberId(eq(MEMBER_ID), eq(TicketOrderStatus.SUCCESS), any()))
                .thenReturn(last);
    }

    private void stubAudienceReservations(Optional<LocalDateTime> last) {
        when(orderPort.findLastEnableDateByCreatorId(eq(MEMBER_ID), eq(TicketOrderStatus.SUCCESS), any()))
                .thenReturn(last);
    }

    private Member member(MemberType type) {
        Member member = Member.builder().email("m@test.com").nickName("회원").memberType(type).build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        return member;
    }
}

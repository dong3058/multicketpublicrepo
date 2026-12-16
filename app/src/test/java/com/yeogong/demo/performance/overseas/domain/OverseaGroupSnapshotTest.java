package com.yeogong.demo.performance.overseas.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("OverseaGroupSnapshot.of")
class OverseaGroupSnapshotTest {

    private static final LocalDate TODAY = LocalDate.of(2031, 3, 10);

    private static OverseaPerformance event(long id, LocalDate start, LocalDate end) {
        OverseaPerformance e = OverseaPerformance.builder()
                .ticketmasterId("TM-" + id).name("Hamilton").url("https://tm/" + id).imageUrl("https://img/" + id)
                .attractionId("K1").venueId("V1").build();
        ReflectionTestUtils.setField(e, "id", id);
        e.updateDetail(null, null, null, null, "London", CountryCode.GB, "Victoria Palace", null,
                start, end, null, null, null);
        return e;
    }

    private static OverseaGroupSnapshot snapshot(OverseaPerformance... events) {
        return OverseaGroupSnapshot.of(List.of(events), TODAY);
    }

    @Test
    @DisplayName("대표는 오늘 이후 가장 가까운 회차이고, 시작일은 대표 회차·종료일은 마지막 회차다")
    void nearestUpcomingIsRepresentative() {
        OverseaGroupSnapshot s = snapshot(
                event(1, TODAY.minusDays(5), null),
                event(2, TODAY.plusDays(9), null),
                event(3, TODAY.plusDays(2), null));

        assertThat(s.ticketmasterId()).isEqualTo("TM-3");
        assertThat(s.url()).isEqualTo("https://tm/3");
        assertThat(s.startDate()).isEqualTo(TODAY.plusDays(2));
        assertThat(s.endDate()).isEqualTo(TODAY.plusDays(9));
        assertThat(s.eventCount()).isEqualTo(3);
        assertThat(s.countryTag()).isEqualTo(CountryTag.GB);
        assertThat(s.venueName()).isEqualTo("Victoria Palace");
    }

    @Test
    @DisplayName("오늘 공연과 진행 중인 회차도 끝나지 않은 회차로 본다")
    void todayAndOngoingAreUpcoming() {
        assertThat(snapshot(event(1, TODAY.minusDays(3), TODAY.plusDays(1)), event(2, TODAY.plusDays(5), null))
                .ticketmasterId()).isEqualTo("TM-1");
        assertThat(snapshot(event(1, TODAY, null), event(2, TODAY.plusDays(1), null))
                .ticketmasterId()).isEqualTo("TM-1");
    }

    @Test
    @DisplayName("예정 회차가 없으면 가장 최근 회차가 대표다")
    void allPast_latestIsRepresentative() {
        assertThat(snapshot(event(1, TODAY.minusDays(20), null), event(2, TODAY.minusDays(1), null))
                .ticketmasterId()).isEqualTo("TM-2");
    }

    @Test
    @DisplayName("날짜 있는 예정 회차가 일정 미정 회차보다 앞선다")
    void undatedComesAfterUpcoming() {
        assertThat(snapshot(event(1, null, null), event(2, TODAY.plusDays(4), null)).ticketmasterId())
                .isEqualTo("TM-2");
    }

    @Test
    @DisplayName("단일 회차면 종료일은 그 회차의 종료일이고, 없으면 시작일과 같다")
    void singleEvent_endDateFallsBackToStartDate() {
        assertThat(snapshot(event(1, TODAY.plusDays(1), null)).endDate()).isEqualTo(TODAY.plusDays(1));
        assertThat(snapshot(event(1, TODAY.plusDays(1), TODAY.plusDays(3))).endDate()).isEqualTo(TODAY.plusDays(3));
    }

    @Test
    @DisplayName("여러 회차가 모두 같은 날이면 종료일은 시작일과 같다")
    void sameDayEvents_endDateEqualsStartDate() {
        OverseaGroupSnapshot s = snapshot(event(1, TODAY.plusDays(2), null), event(2, TODAY.plusDays(2), null));
        assertThat(s.startDate()).isEqualTo(TODAY.plusDays(2));
        assertThat(s.endDate()).isEqualTo(TODAY.plusDays(2));
    }

    @Test
    @DisplayName("예정 회차가 없으면 시작일은 가장 최근 회차 날짜다")
    void allPast_startDateIsLatest() {
        OverseaGroupSnapshot s = snapshot(event(1, TODAY.minusDays(20), null), event(2, TODAY.minusDays(1), null));
        assertThat(s.startDate()).isEqualTo(TODAY.minusDays(1));
        assertThat(s.endDate()).isEqualTo(TODAY.minusDays(1));
    }

    @Test
    @DisplayName("대표 회차에 시작일이 없으면 시작일은 묶음의 첫 회차 시작일이다")
    void representativeWithoutStart_fallsBackToFirst() {
        // 종료일만 있는 회차는 끝나지 않은 회차로 보여 대표가 될 수 있지만 시작일이 없다.
        OverseaGroupSnapshot s = snapshot(event(1, null, TODAY.plusDays(3)), event(2, TODAY.minusDays(4), null));
        assertThat(s.ticketmasterId()).isEqualTo("TM-1");
        assertThat(s.startDate()).isEqualTo(TODAY.minusDays(4));
    }

    @Test
    @DisplayName("날짜가 하나도 없는 묶음은 시작일·종료일 모두 null이다")
    void undatedOnly_bothNull() {
        OverseaGroupSnapshot s = snapshot(event(1, null, null));
        assertThat(s.startDate()).isNull();
        assertThat(s.endDate()).isNull();
    }
}

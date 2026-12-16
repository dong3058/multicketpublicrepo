package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.CrewInfoPort;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.ticket.port.TicketInfoPort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.genre.port.GenrePort;
import com.yeogong.demo.favorite.port.FavoritePort;
import com.yeogong.demo.block.port.BlockPort;
import com.yeogong.demo.event.event.PerformanceDetailCacheEvictEvent;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.CastStaff;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.dto.request.CrewUpdateRequest;
import com.yeogong.demo.performance.dto.request.PerformanceUpdateRequestV2;
import com.yeogong.demo.performance.dto.request.TicketDateUpdateRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoUpdateRequest;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.port.PerformanceSeasonPort;
import com.yeogong.demo.performance.port.AutoCompleteIndex;
import com.yeogong.demo.event.event.PerformanceAutoCompleteSyncEvent;
import com.yeogong.demo.s3file.service.S3Service;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PerformanceUpdateServiceTest {

    @Mock private PerformancePort performancePort;
    @Mock private CrewInfoPort crewInfoPort;
    @Mock private TicketInfoPort ticketInfoPort;
    @Mock private TicketDatePort ticketDatePort;
    @Mock private DiscountPort discountPort;
    @Mock private S3Service s3Service;
    @Mock private GenrePort genrePort;
    @Mock private PerformanceSeasonPort seasonPort;
    @Mock private PerformanceSeasonService seasonService;
    @Mock private FavoritePort favoritePort;
    @Mock private BlockPort blockPort;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private AutoCompleteIndex autoCompleteRedisService;
    @Mock private PerformanceDetailCacheService performanceDetailCacheService;
    @Mock private OrderPort orderPort;
    @Mock private PerformanceUpdateService self;

    @InjectMocks private PerformanceUpdateService performanceUpdateService;

    private static final Long PERFORMANCE_ID = 10L;

    private Performance futurePerformance;

    @BeforeEach
    void setUp() {
        futurePerformance = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5),
                LocalDateTime.now().plusDays(35),
                false);
        // @Lazy @Autowired 필드라 Mockito 생성자 주입 대상이 아니므로 직접 세팅한다.
        ReflectionTestUtils.setField(performanceUpdateService, "self", self);
    }

    // ──────────────── 기본 update 동작 ────────────────

    @Test
    @DisplayName("존재하지 않는 performanceId로 update 호출 시 RuntimeException 발생")
    void update_performanceNotFound_throwsRuntimeException() {
        when(performancePort.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> performanceUpdateService.update(999L, buildBasicRequest(false)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("공연을 찾을 수 없습니다");
    }

    @Test
    @DisplayName("시즌이 없으면 메타데이터만 바뀌고 예외 없이 완료된다")
    void update_noSeason_metaOnly() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);

        performanceUpdateService.update(PERFORMANCE_ID, request);
    }

    // ──────────────── 시즌 단위 수정 (seasonId 기준) ────────────────

    @Test
    @DisplayName("seasonId 시즌의 예매가 열렸으면 티켓 값 변경을 거부한다 (일반·오픈런 공통)")
    void update_openedSeason_ticketChange_throws() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(30), true);
        PerformanceSeason season = openedSeason(perf, 1);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(season));

        PerformanceUpdateRequestV2 request = buildMetaOnlyRequest(true);
        ReflectionTestUtils.setField(request, "seasonId", season.getId());
        ReflectionTestUtils.setField(request, "amount", 300L);

        assertThatThrownBy(() -> performanceUpdateService.update(PERFORMANCE_ID, request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("티켓 예매가 시작된 시즌");
        verify(seasonService, never()).applySeasonDiff(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("seasonId 시즌의 예매가 열렸으면 예매 가능 일자 변경도 거부하지만, 같은 값을 보내면 통과한다")
    void update_openedSeason_ticketOpenDate() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(30), false);
        PerformanceSeason season = openedSeason(perf, 1);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(season));

        PerformanceUpdateRequestV2 same = buildMetaOnlyRequest(false);
        ReflectionTestUtils.setField(same, "seasonId", season.getId());
        ReflectionTestUtils.setField(same, "ticketOpenDate", season.getTicketOpenDate());
        performanceUpdateService.update(PERFORMANCE_ID, same);

        PerformanceUpdateRequestV2 changed = buildMetaOnlyRequest(false);
        ReflectionTestUtils.setField(changed, "seasonId", season.getId());
        ReflectionTestUtils.setField(changed, "ticketOpenDate", LocalDateTime.now().minusDays(1));
        assertThatThrownBy(() -> performanceUpdateService.update(PERFORMANCE_ID, changed))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("티켓 예매가 시작된 시즌");
    }

    @Test
    @DisplayName("다른 공연의 seasonId면 404")
    void update_foreignSeasonId_throws() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(upcomingSeason(futurePerformance, 1)));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "seasonId", 999L);
        ReflectionTestUtils.setField(request, "amount", 10L);

        assertThatThrownBy(() -> performanceUpdateService.update(PERFORMANCE_ID, request))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("seasonId 시즌이 예매 전이면 좌석 수·회차·티켓 종류 diff를 그 시즌에 위임한다(이전 시즌을 함께 넘김)")
    void update_upcomingSeason_delegatesDiff() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(30), true);
        PerformanceSeason first = openedSeason(perf, 1);
        PerformanceSeason future = buildSeason(perf, 2, LocalDateTime.now().plusDays(70),
                LocalDateTime.now().plusDays(100), LocalDateTime.now().plusDays(10));
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(first, future));

        List<TicketDateUpdateRequest> dates = List.of(new TicketDateUpdateRequest(null, LocalDateTime.now().plusDays(80), false));
        List<TicketInfoUpdateRequest> infos = List.of(new TicketInfoUpdateRequest(null, TicketType.NORMAL, 50000L, false));
        PerformanceUpdateRequestV2 request = buildMetaOnlyRequest(true);
        ReflectionTestUtils.setField(request, "seasonId", future.getId());
        ReflectionTestUtils.setField(request, "amount", 200L);
        ReflectionTestUtils.setField(request, "ticketDates", dates);
        ReflectionTestUtils.setField(request, "ticketInfos", infos);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(seasonService).applySeasonDiff(eq(perf), eq(first), eq(future), eq(200L), eq(dates), eq(infos),
                isNull(), any(LocalDateTime.class));
        verify(seasonService, never()).createNextSeason(any(), any(), any(), any(), any(), any(), any(), any());
        verify(seasonService).syncPerformanceSummary(perf);
    }

    @Test
    @DisplayName("seasonId 시즌이 예매 전이면 요청의 예매 가능 일자로 바뀌고, 첫 회차보다 늦으면 거부된다")
    void update_upcomingSeason_ticketOpenDate() {
        PerformanceSeason season = upcomingSeason(futurePerformance, 1);   // 첫 회차 = now+5
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(season));

        LocalDateTime newOpen = LocalDateTime.now().plusDays(2);
        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "seasonId", season.getId());
        ReflectionTestUtils.setField(request, "ticketOpenDate", newOpen);
        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(season.getTicketOpenDate()).isEqualTo(newOpen);

        PerformanceUpdateRequestV2 late = buildBasicRequest(false);
        ReflectionTestUtils.setField(late, "seasonId", season.getId());
        ReflectionTestUtils.setField(late, "ticketOpenDate", LocalDateTime.now().plusDays(6));
        assertThatThrownBy(() -> performanceUpdateService.update(PERFORMANCE_ID, late))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("첫 회차 이전");
    }

    @Test
    @DisplayName("seasonId 없이 티켓 값을 보내면 오픈런은 마지막 시즌 뒤에 새 시즌을 만든다(id 없는 항목만, ticketOpenDate = 새 시즌 예매 가능 일자)")
    void update_noSeasonId_openRun_createsNextSeason() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(30), true);
        PerformanceSeason season = openedSeason(perf, 1);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(season));

        LocalDateTime nextDate = LocalDateTime.now().plusDays(40);
        LocalDateTime openAt = LocalDateTime.now().plusDays(10);
        PerformanceUpdateRequestV2 request = buildMetaOnlyRequest(true);
        ReflectionTestUtils.setField(request, "ticketDates", List.of(
                new TicketDateUpdateRequest(null, nextDate, false),
                new TicketDateUpdateRequest(77L, null, true)));          // id 있는 항목은 새 시즌 생성에 쓰이지 않는다
        ReflectionTestUtils.setField(request, "ticketInfos", List.of(
                new TicketInfoUpdateRequest(null, TicketType.NORMAL, 45000L, false)));
        ReflectionTestUtils.setField(request, "ticketOpenDate", openAt);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(seasonService).createNextSeason(eq(perf), eq(season), eq(openAt), isNull(),
                eq(List.of(nextDate)),
                argThat(list -> list != null && list.size() == 1 && list.get(0).getPrice() == 45000L),
                isNull(), any(LocalDateTime.class));
    }

    @Test
    @DisplayName("일반 공연은 seasonId 없이 티켓 값을 보내면(시즌 추가) 거부된다")
    void update_noSeasonId_normal_throws() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(30), false);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(upcomingSeason(perf, 1)));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "amount", 300L);

        assertThatThrownBy(() -> performanceUpdateService.update(PERFORMANCE_ID, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("시즌을 추가할 수 없습니다");
    }

    @Test
    @DisplayName("일반 공연도 오픈런으로 바꾸면 seasonId 없이 보낸 회차로 다음 시즌이 생긴다")
    void update_normalToOpenRun_createsNextSeason() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(30), false);
        PerformanceSeason season = openedSeason(perf, 1);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(season));

        LocalDateTime nextDate = LocalDateTime.now().plusDays(40);
        LocalDateTime openAt = LocalDateTime.now().plusDays(10);
        PerformanceUpdateRequestV2 request = buildMetaOnlyRequest(true);
        ReflectionTestUtils.setField(request, "ticketDates", List.of(new TicketDateUpdateRequest(null, nextDate, false)));
        ReflectionTestUtils.setField(request, "ticketOpenDate", openAt);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(perf.getIsOpenRun()).isTrue();
        verify(seasonService).createNextSeason(eq(perf), eq(season), eq(openAt), isNull(),
                eq(List.of(nextDate)), isNull(), isNull(), any(LocalDateTime.class));
    }

    @Test
    @DisplayName("예매가 열린 뒤에도 title·synopsis 등 메타데이터 수정은 허용된다")
    void update_afterTicketOpen_metaOnly_noException() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(30), false);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(openedSeason(perf, 1)));

        performanceUpdateService.update(PERFORMANCE_ID, buildMetaOnlyRequest(false));

        verify(seasonService, never()).applySeasonDiff(any(), any(), any(), any(), any(), any(), any(), any());
        verify(seasonService, never()).createNextSeason(any(), any(), any(), any(), any(), any(), any(), any());
    }

    // ──────────────── 포스터 URL 업데이트 ────────────────

    @Test
    @DisplayName("posterChanged=true이고 posterImageUrl이 있으면 performance.updatePosterUrl이 호출된다")
    void update_posterChanged_withUrl_updatesPosterUrl() {
        Performance spyPerf = spy(futurePerformance);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(spyPerf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "posterChanged", true);
        ReflectionTestUtils.setField(request, "posterImageUrl", "https://cdn.example.com/poster.jpg");

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(spyPerf).updatePosterUrl("https://cdn.example.com/poster.jpg");
    }

    @Test
    @DisplayName("posterChanged=false이면 updatePosterUrl을 호출하지 않는다")
    void update_posterNotChanged_skipsUrlUpdate() {
        Performance spyPerf = spy(futurePerformance);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(spyPerf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "posterChanged", false);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(spyPerf, never()).updatePosterUrl(any());
    }

    @Test
    @DisplayName("posterChanged=true이지만 posterImageUrl이 null이면 updatePosterUrl을 호출하지 않는다")
    void update_posterChanged_nullUrl_skipsUpdate() {
        Performance spyPerf = spy(futurePerformance);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(spyPerf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "posterChanged", true);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(spyPerf, never()).updatePosterUrl(any());
    }

    // ──────────────── 크루 업데이트 ────────────────

    @Test
    @DisplayName("imageChanged=true이고 profileImageUrl이 있으면 crew.updateProfileImage가 호출된다")
    void update_crewImageChanged_withUrl_updatesProfileImage() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));

        CrewInfo spyCrew = spy(buildCrewInfo(20L));
        when(crewInfoPort.findById(20L)).thenReturn(Optional.of(spyCrew));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "crews",
                List.of(buildCrewUpdateRequest(20L, "크루A", CastStaff.CAST, true,
                        "https://cdn.example.com/crew.jpg", false)));

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(spyCrew).updateProfileImage("https://cdn.example.com/crew.jpg");
    }

    @Test
    @DisplayName("imageChanged=false이면 crew.updateProfileImage를 호출하지 않는다")
    void update_crewImageNotChanged_skipsProfileImageUpdate() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));

        CrewInfo spyCrew = spy(buildCrewInfo(20L));
        when(crewInfoPort.findById(20L)).thenReturn(Optional.of(spyCrew));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "crews",
                List.of(buildCrewUpdateRequest(20L, "크루A", CastStaff.CAST, false, null, false)));

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(spyCrew, never()).updateProfileImage(any());
    }

    @Test
    @DisplayName("deleted=true인 크루는 deleteById가 호출된다")
    void update_crewDeleted_deletesById() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "crews",
                List.of(buildCrewUpdateRequest(20L, "크루A", CastStaff.CAST, false, null, true)));

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(crewInfoPort).deleteById(20L);
    }

    @Test
    @DisplayName("crewId=null인 크루는 profileImageUrl을 포함하여 신규 CrewInfo로 저장된다")
    void update_newCrew_savesNewCrewInfo() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));
        when(crewInfoPort.save(any(CrewInfo.class))).thenReturn(buildCrewInfo(30L));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "crews",
                List.of(buildCrewUpdateRequest(null, "신규크루", CastStaff.STAFF, false,
                        "https://cdn.example.com/new-crew.jpg", false)));

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(crewInfoPort).save(argThat(c ->
                "https://cdn.example.com/new-crew.jpg".equals(c.getProfileImage())));
    }

    @Test
    @DisplayName("task.md 6번 — 신규 크루의 orderIndex는 기존 최대 orderIndex 다음부터 이어서 채번된다")
    void update_newCrew_orderIndexContinuesFromExistingMax() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));
        futurePerformance.updateCrewInfos(List.of(
                CrewInfo.builder().performance(futurePerformance).name("기존A").castStaff(CastStaff.CAST).orderIndex(0).build(),
                CrewInfo.builder().performance(futurePerformance).name("기존B").castStaff(CastStaff.CAST).orderIndex(4).build()));
        when(crewInfoPort.save(any(CrewInfo.class))).thenReturn(buildCrewInfo(30L));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "crews",
                List.of(buildCrewUpdateRequest(null, "신규크루", CastStaff.STAFF, false, null, false)));

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(crewInfoPort).save(argThat(c -> c.getOrderIndex() == 5));
    }

    // ──────────────── 시즌 없음 / 티켓 값 없음 ────────────────

    @Test
    @DisplayName("시즌이 없는 공연에 티켓 값을 보내면 첫 시즌을 만든다")
    void update_noSeason_withTickets_createsFirstSeason() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));
        PerformanceSeason created = upcomingSeason(futurePerformance, 1);
        when(seasonService.createSeason(any(), anyInt(), any(), any(), any(), any(), any())).thenReturn(created);

        LocalDateTime date = LocalDateTime.now().plusDays(6);
        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "amount", 100L);
        ReflectionTestUtils.setField(request, "ticketDates", List.of(new TicketDateUpdateRequest(null, date, false)));

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(seasonService).createSeason(eq(futurePerformance), eq(1), any(),
                eq(100L), eq(List.of(date)), isNull(), isNull());
    }

    @Test
    @DisplayName("티켓 값을 하나도 보내지 않으면 시즌을 만들거나 고치지 않는다")
    void update_noTicketFields_skipsSeasonWrites() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));

        performanceUpdateService.update(PERFORMANCE_ID, buildBasicRequest(false));

        verify(seasonService, never()).createSeason(any(), anyInt(), any(), any(), any(), any(), any());
        verify(seasonService, never()).createNextSeason(any(), any(), any(), any(), any(), any(), any(), any());
    }

    // ──────────────── limitTime 수정 ────────────────

    @Test
    @DisplayName("update 시 limitTime=30이면 performance.updateLimitTime(30)이 호출된다")
    void update_withLimitTime_callsUpdateLimitTime() {
        Performance spyPerf = spy(futurePerformance);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(spyPerf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "limitTime", 30);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(spyPerf).updateLimitTime(30);
    }

    @Test
    @DisplayName("update 시 limitTime=null이면 기존 마감 시간이 유지되고, 0을 보내면 0(회차 시작까지 예매)으로 바뀐다")
    void update_withNullLimitTime_keepsExisting() {
        futurePerformance.updateLimitTime(60);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));

        performanceUpdateService.update(PERFORMANCE_ID, buildBasicRequest(false));
        assertThat(futurePerformance.getLimitTime()).isEqualTo(60);

        PerformanceUpdateRequestV2 zero = buildBasicRequest(false);
        ReflectionTestUtils.setField(zero, "limitTime", 0);
        performanceUpdateService.update(PERFORMANCE_ID, zero);
        assertThat(futurePerformance.getLimitTime()).isZero();
    }

    // ──────────────── inquiryContent / maxReservationPerPerson ────────────────

    @Test
    @DisplayName("update 시 inquiryContent와 maxReservationPerPerson이 설정되면 updateInquiryInfo가 호출된다")
    void update_withInquiryInfo_callsUpdateInquiryInfo() {
        Performance spyPerf = spy(futurePerformance);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(spyPerf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "inquiryContent", "02-1234-5678");
        ReflectionTestUtils.setField(request, "maxReservationPerPerson", 4);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(spyPerf).updateInquiryInfo("02-1234-5678", 4);
    }

    @Test
    @DisplayName("inquiryContent 수정 후 새 값이 반영된다")
    void update_changeInquiryContent_newValueApplied() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        perf.updateInquiryInfo("02-old-number", 4);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        ReflectionTestUtils.setField(request, "inquiryContent", "02-new-number");
        ReflectionTestUtils.setField(request, "maxReservationPerPerson", 6);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(perf.getInquiryContent()).isEqualTo("02-new-number");
        assertThat(perf.getMaxReservationPerPerson()).isEqualTo(6);
    }

    // ──────────────── KOPIS 전송 정보 ────────────────

    @Test
    @DisplayName("공연 시작 전이면 KOPIS 전송 여부와 극작가/단독판매/수상실적이 반영된다")
    void update_beforeStart_kopisSendInfoApplied() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        setKopisSendInfo(request, true, "빅토르 위고", true, "작품상");

        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(perf.isKopisSendEnabled()).isTrue();
        assertThat(perf.getPrfOriginator()).isEqualTo("빅토르 위고");
        assertThat(perf.getSingleSale()).isTrue();
        assertThat(perf.getAwards()).isEqualTo("작품상");
    }

    @Test
    @DisplayName("kopisSendEnabled가 null이면 KOPIS 전송 정보는 그대로 유지된다")
    void update_kopisSendEnabledNull_keepsExisting() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        perf.updateKopisSendInfo(true, "빅토르 위고", true, "작품상");
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));

        performanceUpdateService.update(PERFORMANCE_ID, buildBasicRequest(false));

        assertThat(perf.isKopisSendEnabled()).isTrue();
        assertThat(perf.getPrfOriginator()).isEqualTo("빅토르 위고");
    }

    @Test
    @DisplayName("KOPIS 전송을 켜면서 단독판매 여부를 비우면 N(false)으로 저장된다 — KOPIS 필수 Y/N")
    void update_kopisSendEnabled_singleSaleNull_storesFalse() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        setKopisSendInfo(request, true, null, null, null);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(futurePerformance.isKopisSendEnabled()).isTrue();
        assertThat(futurePerformance.getSingleSale()).isFalse();
        assertThat(futurePerformance.getPrfOriginator()).isNull();
        assertThat(futurePerformance.getAwards()).isNull();
    }

    @Test
    @DisplayName("예매 오픈 이후 단독판매 여부를 비운 채(=N) 다시 보내도 저장값 N과 같아 변경으로 보지 않는다")
    void update_afterTicketOpen_singleSaleNullResend_notTreatedAsChange() {
        Performance salesOpen = buildSalesOpenPerformance();
        salesOpen.updateKopisSendInfo(true, null, null, null);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(salesOpen));
        when(seasonService.getSeasons(PERFORMANCE_ID)).thenReturn(List.of(openedSeason(salesOpen, 1)));

        PerformanceUpdateRequestV2 request = buildMetaOnlyRequest(false);
        setKopisSendInfo(request, true, null, null, null);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(salesOpen.getSingleSale()).isFalse();
    }

    @Test
    @DisplayName("KOPIS 전송을 끄면 극작가/단독판매/수상실적도 비워진다")
    void update_kopisSendDisabled_clearsExtraInfo() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        perf.updateKopisSendInfo(true, "빅토르 위고", true, "작품상");
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        setKopisSendInfo(request, false, "무시되는 값", true, "무시되는 값");

        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(perf.isKopisSendEnabled()).isFalse();
        assertThat(perf.getPrfOriginator()).isNull();
        assertThat(perf.getSingleSale()).isNull();
        assertThat(perf.getAwards()).isNull();
    }

    @Test
    @DisplayName("일반 공연은 예매 오픈 이후 극작가/단독판매/수상실적을 바꾸면 IllegalStateException 발생")
    void update_afterStart_kopisExtraInfoChanged_throwsIllegalStateException() {
        Performance pastPerf = buildSalesOpenPerformance();
        pastPerf.updateKopisSendInfo(true, "빅토르 위고", null, null);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(pastPerf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        setKopisSendInfo(request, true, "다른 작가", null, null);

        assertThatThrownBy(() -> performanceUpdateService.update(PERFORMANCE_ID, request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("KOPIS 전송 정보");
    }

    @Test
    @DisplayName("일반 공연도 판매 이력이 있으면 예매 오픈 여부와 무관하게 KOPIS 전송 여부를 바꿀 수 없다")
    void update_normal_afterTicketOpen_kopisToggle_throwsIllegalStateException() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));
        when(orderPort.existsByPerformance_IdAndPaidAtIsNotNull(PERFORMANCE_ID)).thenReturn(true);

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        setKopisSendInfo(request, true, null, null, null);

        assertThatThrownBy(() -> performanceUpdateService.update(PERFORMANCE_ID, request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("KOPIS 전송 여부를 변경할 수 없습니다");
    }

    @Test
    @DisplayName("일반 공연도 판매 이력이 없으면(예매 오픈 전후 무관) KOPIS 전송 여부를 바꿀 수 있다")
    void update_normal_beforeTicketOpen_kopisToggle_allowed() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));
        when(orderPort.existsByPerformance_IdAndPaidAtIsNotNull(PERFORMANCE_ID)).thenReturn(false);

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        setKopisSendInfo(request, true, null, null, null);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(futurePerformance.isKopisSendEnabled()).isTrue();
        verify(orderPort).existsByPerformance_IdAndPaidAtIsNotNull(PERFORMANCE_ID);
    }

    @Test
    @DisplayName("판매 이력이 있으면 오픈런도 KOPIS 전송 여부를 바꿀 수 없다")
    void update_openRun_withSalesHistory_kopisToggle_throwsIllegalStateException() {
        LocalDateTime pastStart = LocalDateTime.now().minusDays(1);
        Performance openRun = buildPerformance(PERFORMANCE_ID, pastStart, null, true);
        openRun.updateKopisSendInfo(true, null, null, null);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(openRun));
        when(orderPort.existsByPerformance_IdAndPaidAtIsNotNull(PERFORMANCE_ID)).thenReturn(true);

        PerformanceUpdateRequestV2 request = buildBasicRequest(true);
        setKopisSendInfo(request, false, null, null, null);

        assertThatThrownBy(() -> performanceUpdateService.update(PERFORMANCE_ID, request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("판매 이력");
    }

    @Test
    @DisplayName("오픈런은 판매 이력이 없으면 공연 시작 이후라도 KOPIS 전송 여부를 바꿀 수 있다")
    void update_openRun_noSalesHistory_afterStart_kopisToggle_allowed() {
        LocalDateTime pastStart = LocalDateTime.now().minusDays(1);
        Performance openRun = buildPerformance(PERFORMANCE_ID, pastStart, null, true);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(openRun));
        when(orderPort.existsByPerformance_IdAndPaidAtIsNotNull(PERFORMANCE_ID)).thenReturn(false);

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        setKopisSendInfo(request, true, "빅토르 위고", null, null);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(openRun.isKopisSendEnabled()).isTrue();
        assertThat(openRun.getPrfOriginator()).isEqualTo("빅토르 위고");
    }

    @Test
    @DisplayName("판매 이력이 있어도 전송 여부를 그대로 두면 판매 이력 조회 없이 통과한다")
    void update_kopisToggleUnchanged_skipsSalesHistoryCheck() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        perf.updateKopisSendInfo(true, null, null, null);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(perf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        setKopisSendInfo(request, true, "빅토르 위고", true, null);

        performanceUpdateService.update(PERFORMANCE_ID, request);

        verify(orderPort, never()).existsByPerformance_IdAndPaidAtIsNotNull(any());
        assertThat(perf.getPrfOriginator()).isEqualTo("빅토르 위고");
    }

    @Test
    @DisplayName("공연 시작 이후라도 KOPIS 전송 정보를 기존값 그대로 보내면 허용된다")
    void update_afterStart_kopisSendInfoUnchanged_allowed() {
        LocalDateTime pastStart = LocalDateTime.now().minusDays(1);
        Performance pastPerf = buildPerformance(PERFORMANCE_ID, pastStart, LocalDateTime.now().plusDays(30), false);
        pastPerf.updateKopisSendInfo(true, "빅토르 위고", null, null);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(pastPerf));

        PerformanceUpdateRequestV2 request = buildBasicRequest(false);
        setKopisSendInfo(request, true, "빅토르 위고", null, "");

        performanceUpdateService.update(PERFORMANCE_ID, request);

        assertThat(pastPerf.isKopisSendEnabled()).isTrue();
        assertThat(pastPerf.getAwards()).isNull();
    }

    private void setKopisSendInfo(PerformanceUpdateRequestV2 request, Boolean enabled,
                                  String prfOriginator, Boolean singleSale, String awards) {
        ReflectionTestUtils.setField(request, "kopisSendEnabled", enabled);
        ReflectionTestUtils.setField(request, "prfOriginator", prfOriginator);
        ReflectionTestUtils.setField(request, "singleSale", singleSale);
        ReflectionTestUtils.setField(request, "awards", awards);
    }

    // ──────────────── Redis ────────────────

    @Test
    @DisplayName("update 성공 시 자동완성 Redis는 직접 쓰지 않고 PERFORMANCE_AUTOCOMPLETE_SYNC outbox를 적재한다")
    void update_publishesAutoCompleteSyncEvent() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));

        performanceUpdateService.update(PERFORMANCE_ID, buildBasicRequest(false));

        verify(outboxEventPublisher).publish(
                OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC, new PerformanceAutoCompleteSyncEvent(PERFORMANCE_ID));
    }

    // ──────────────── L1 캐시 무효화 ────────────────

    @Test
    @DisplayName("update 성공 시 공개 상세 조회 L1 캐시 무효화 이벤트가 outbox에 발행된다")
    void update_publishesPerformanceDetailCacheEvictEvent() {
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(futurePerformance));

        performanceUpdateService.update(PERFORMANCE_ID, buildBasicRequest(false));

        verify(outboxEventPublisher).publish(
                OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT,
                new PerformanceDetailCacheEvictEvent(PERFORMANCE_ID));
    }

    // ──────────────── deletePerformance ────────────────

    @Test
    @DisplayName("deletePerformance: performance soft-delete, s3파일 일괄 삭제가 호출된다")
    void deletePerformance_success_allSoftDeleteCalled() {
        Performance performance = spy(buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false));
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(performance));

        performanceUpdateService.deletePerformance(PERFORMANCE_ID);

        verify(performance).updateDeleted();
        verify(s3Service).bulkDeleteByCdnUrls(anyList());
        verify(performance).clearCrewInfos();
        verify(performance).clearGenreAssociations();
        verify(seasonPort).softDeleteAllByPerformanceId(PERFORMANCE_ID);
        verify(ticketDatePort).softDeleteAllByPerformanceId(PERFORMANCE_ID);
        verify(ticketInfoPort).softDeleteAllByPerformanceId(PERFORMANCE_ID);
        verify(discountPort).softDeleteAllByPerformanceId(PERFORMANCE_ID);
        verify(favoritePort).softDeleteAllByPerformanceId(PERFORMANCE_ID);
        verify(blockPort).softDeleteAllByPerformanceId(PERFORMANCE_ID);
    }

    @Test
    @DisplayName("deletePerformance: 포스터·상세 이미지·출연진 프로필 이미지를 모두 스토리지에서 지운다")
    void deletePerformance_deletesAllImages() {
        Performance performance = buildPerformanceWithImages();
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(performance));

        performanceUpdateService.deletePerformance(PERFORMANCE_ID);

        verify(s3Service).bulkDeleteByCdnUrls(List.of("poster.png", "detail-1.png", "crew.png"));
    }

    @Test
    @DisplayName("deletePerformance: crewInfos가 실제로 비워진다(orphanRemoval에 의한 hard-delete)")
    void deletePerformance_clearsCrewInfos() {
        Performance performance = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        performance.updateCrewInfos(List.of(buildCrewInfo(1L)));
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(performance));

        performanceUpdateService.deletePerformance(PERFORMANCE_ID);

        assertThat(performance.getCrewInfos()).isEmpty();
    }

    @Test
    @DisplayName("deletePerformance 성공 시 자동완성 제거도 PERFORMANCE_AUTOCOMPLETE_SYNC outbox로 위임된다")
    void deletePerformance_removesFromAutoCompleteRedis() {
        Performance performance = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(performance));

        performanceUpdateService.deletePerformance(PERFORMANCE_ID);

        verify(outboxEventPublisher).publish(
                OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC, new PerformanceAutoCompleteSyncEvent(PERFORMANCE_ID));
    }

    @Test
    @DisplayName("deletePerformance 성공 시 공개 상세 조회 L1 캐시 무효화 이벤트가 outbox에 발행된다")
    void deletePerformance_publishesPerformanceDetailCacheEvictEvent() {
        Performance performance = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(performance));

        performanceUpdateService.deletePerformance(PERFORMANCE_ID);

        verify(outboxEventPublisher).publish(
                OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT,
                new PerformanceDetailCacheEvictEvent(PERFORMANCE_ID));
    }

    @Test
    @DisplayName("deletePerformance: 존재하지 않는 performanceId는 RuntimeException 발생")
    void deletePerformance_performanceNotFound_throwsRuntimeException() {
        when(performancePort.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> performanceUpdateService.deletePerformance(999L))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("없는 공연");
    }

    @Test
    @DisplayName("deletePerformance: 이미 삭제된 공연이면 early return")
    void deletePerformance_alreadyDeleted_earlyReturn() {
        Performance deleted = mock(Performance.class);
        when(deleted.isDeleted()).thenReturn(true);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(deleted));

        performanceUpdateService.deletePerformance(PERFORMANCE_ID);

        verify(deleted, never()).updateDeleted();
        verifyNoInteractions(s3Service);
        verifyNoInteractions(outboxEventPublisher);
    }

    // ──────────────── closeForWithdrawal ────────────────

    @Test
    @DisplayName("closeForWithdrawal: 삭제 표시를 하고 회차·찜·차단을 지우되 이미지·출연진·장르·시즌·티켓 종류·할인은 남긴다")
    void closeForWithdrawal_marksDeletedButKeepsPerformanceData() {
        Performance performance = buildPerformanceWithImages();
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(performance));

        performanceUpdateService.closeForWithdrawal(PERFORMANCE_ID);

        assertThat(performance.isDeleted()).isTrue();
        assertThat(performance.getCrewInfos()).hasSize(1);
        assertThat(performance.getPosterUrl()).isEqualTo("poster.png");
        verifyNoInteractions(s3Service);
        verify(ticketDatePort).softDeleteAllByPerformanceId(PERFORMANCE_ID);
        verify(favoritePort).softDeleteAllByPerformanceId(PERFORMANCE_ID);
        verify(blockPort).softDeleteAllByPerformanceId(PERFORMANCE_ID);
        verify(seasonPort, never()).softDeleteAllByPerformanceId(any());
        verify(ticketInfoPort, never()).softDeleteAllByPerformanceId(any());
        verify(discountPort, never()).softDeleteAllByPerformanceId(any());
    }

    @Test
    @DisplayName("closeForWithdrawal: 공연마다 캐시 무효화 outbox 이벤트를 발행하지 않는다(호출부가 한 번에 지움)")
    void closeForWithdrawal_publishesNoCacheEvents() {
        Performance performance = buildPerformanceWithImages();
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(performance));

        performanceUpdateService.closeForWithdrawal(PERFORMANCE_ID);

        verifyNoInteractions(outboxEventPublisher, autoCompleteRedisService, performanceDetailCacheService);
    }

    @Test
    @DisplayName("closeForWithdrawal: 창작자가 이미 직접 삭제한 공연이면 아무것도 하지 않는다")
    void closeForWithdrawal_alreadyDeleted_noop() {
        Performance deleted = mock(Performance.class);
        when(deleted.isDeleted()).thenReturn(true);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(deleted));

        performanceUpdateService.closeForWithdrawal(PERFORMANCE_ID);

        verifyNoInteractions(ticketDatePort, outboxEventPublisher);
    }

    // ──────────────── closePerformancesByMember ────────────────

    @Test
    @DisplayName("closePerformancesByMember: 회원이 등록한 공연마다 self를 통해 closeForWithdrawal이 호출된다")
    void closePerformancesByMember_callsCloseForEachId() {
        Long memberId = 1L;
        when(performancePort.findIdsByMemberId(memberId))
                .thenReturn(List.of(11L, 12L, 13L));

        performanceUpdateService.closePerformancesByMember(memberId);

        verify(self).closeForWithdrawal(11L);
        verify(self).closeForWithdrawal(12L);
        verify(self).closeForWithdrawal(13L);
    }

    @Test
    @DisplayName("closePerformancesByMember: 공연을 모두 정리한 뒤 자동완성 Redis와 상세 L1 캐시를 한 번에 지운다")
    void closePerformancesByMember_bulkEvictsCachesAfterClosing() {
        Long memberId = 1L;
        when(performancePort.findIdsByMemberId(memberId)).thenReturn(List.of(11L, 12L));

        performanceUpdateService.closePerformancesByMember(memberId);

        org.mockito.InOrder inOrder = inOrder(self, autoCompleteRedisService, performanceDetailCacheService);
        inOrder.verify(self).closeForWithdrawal(11L);
        inOrder.verify(self).closeForWithdrawal(12L);
        inOrder.verify(autoCompleteRedisService).removeAll(List.of("11", "12"), PerformanceType.PERFORMANCE);
        inOrder.verify(performanceDetailCacheService).invalidateAll(List.of(11L, 12L));
        verifyNoInteractions(outboxEventPublisher);
    }

    @Test
    @DisplayName("closePerformancesByMember: 한 건이 실패하면 그 즉시 멈추고 예외가 전파된다 (fail-fast)")
    void closePerformancesByMember_stopsAtFirstFailure() {
        Long memberId = 1L;
        when(performancePort.findIdsByMemberId(memberId))
                .thenReturn(List.of(11L, 12L));
        doThrow(new RuntimeException("실패")).when(self).closeForWithdrawal(11L);

        assertThatThrownBy(() -> performanceUpdateService.closePerformancesByMember(memberId))
                .isInstanceOf(RuntimeException.class);

        verify(self).closeForWithdrawal(11L);
        verify(self, never()).closeForWithdrawal(12L);
        verifyNoInteractions(autoCompleteRedisService, performanceDetailCacheService);
    }

    // ──────────────── helpers ────────────────

    private Performance buildPerformance(Long id, LocalDateTime startDate, LocalDateTime endDate,
                                         boolean isOpenRun) {
        Performance perf = Performance.builder()
                .title("테스트 공연")
                .venue_name("테스트 극장")
                .start_date(startDate)
                .end_date(endDate)
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(isOpenRun)
                .ticketLinks(List.of("http://ticket.test.com"))
                .build();
        ReflectionTestUtils.setField(perf, "id", id);
        return perf;
    }

    private PerformanceSeason openedSeason(Performance perf, int seasonNo) {
        return buildSeason(perf, seasonNo, LocalDateTime.now().minusDays(2));
    }

    private PerformanceSeason upcomingSeason(Performance perf, int seasonNo) {
        return buildSeason(perf, seasonNo, LocalDateTime.now().plusDays(1));
    }

    private PerformanceSeason buildSeason(Performance perf, int seasonNo, LocalDateTime ticketOpenDate) {
        return buildSeason(perf, seasonNo, perf.getStart_date(), perf.getEnd_date(), ticketOpenDate);
    }

    private PerformanceSeason buildSeason(Performance perf, int seasonNo, LocalDateTime startDate,
                                          LocalDateTime endDate, LocalDateTime ticketOpenDate) {
        PerformanceSeason season = PerformanceSeason.builder()
                .performance(perf)
                .seasonNo(seasonNo)
                .startDate(startDate)
                .endDate(endDate)
                .ticketOpenDate(ticketOpenDate)
                .amount(100L)
                .build();
        ReflectionTestUtils.setField(season, "id", 100L + seasonNo);
        return season;
    }

    private Performance buildPerformanceWithImages() {
        Performance performance = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        performance.updatePosterUrl("poster.png");
        performance.updateDetailImageUrls(List.of("detail-1.png"));
        CrewInfo crew = buildCrewInfo(1L);
        crew.updateProfileImage("crew.png");
        performance.updateCrewInfos(List.of(crew));
        return performance;
    }

    private CrewInfo buildCrewInfo(Long id) {
        CrewInfo crew = CrewInfo.builder()
                .performance(futurePerformance)
                .name("크루")
                .castStaff(CastStaff.CAST)
                .build();
        ReflectionTestUtils.setField(crew, "id", id);
        return crew;
    }

    private PerformanceUpdateRequestV2 buildBasicRequest(boolean isOpenRun) {
        PerformanceUpdateRequestV2 request = new PerformanceUpdateRequestV2();
        ReflectionTestUtils.setField(request, "title", "수정된 공연");
        ReflectionTestUtils.setField(request, "venueName", "수정된 극장");
        ReflectionTestUtils.setField(request, "region", Region.SEOUL);
        ReflectionTestUtils.setField(request, "isOpenRun", isOpenRun);
        ReflectionTestUtils.setField(request, "runTime", "90분");
        ReflectionTestUtils.setField(request, "ageLimit", 0);
        ReflectionTestUtils.setField(request, "synopsis", "수정된 시놉시스");
        ReflectionTestUtils.setField(request, "posterChanged", false);
        return request;
    }

    /** 예매는 이미 열렸지만(ticketOpenDate 과거) 공연은 아직 시작 전인 일반 공연. */
    private Performance buildSalesOpenPerformance() {
        Performance perf = buildPerformance(PERFORMANCE_ID,
                LocalDateTime.now().plusDays(5), LocalDateTime.now().plusDays(35), false);
        ReflectionTestUtils.setField(perf, "ticketOpenDate", LocalDateTime.now().minusDays(1));
        return perf;
    }

    private PerformanceUpdateRequestV2 buildMetaOnlyRequest(boolean isOpenRun) {
        PerformanceUpdateRequestV2 request = new PerformanceUpdateRequestV2();
        ReflectionTestUtils.setField(request, "title", "수정된 공연");
        ReflectionTestUtils.setField(request, "venueName", "수정된 극장");
        ReflectionTestUtils.setField(request, "region", Region.SEOUL);
        ReflectionTestUtils.setField(request, "isOpenRun", isOpenRun);
        ReflectionTestUtils.setField(request, "runTime", "90분");
        ReflectionTestUtils.setField(request, "ageLimit", 0);
        ReflectionTestUtils.setField(request, "synopsis", "수정된 시놉시스");
        ReflectionTestUtils.setField(request, "posterChanged", false);
        return request;
    }

    private CrewUpdateRequest buildCrewUpdateRequest(Long crewId, String name, CastStaff castStaff,
                                                     boolean imageChanged, String profileImageUrl,
                                                     boolean deleted) {
        CrewUpdateRequest req = new CrewUpdateRequest();
        ReflectionTestUtils.setField(req, "crewId", crewId);
        ReflectionTestUtils.setField(req, "name", name);
        ReflectionTestUtils.setField(req, "castStaff", castStaff);
        ReflectionTestUtils.setField(req, "imageChanged", imageChanged);
        ReflectionTestUtils.setField(req, "profileImageUrl", profileImageUrl);
        ReflectionTestUtils.setField(req, "deleted", deleted);
        return req;
    }
}

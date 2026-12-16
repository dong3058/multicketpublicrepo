package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.port.CrewInfoPort;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.genre.port.GenrePort;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.CastStaff;
import com.yeogong.demo.performance.dto.request.CrewInfoRequest;
import com.yeogong.demo.performance.dto.request.PerformanceRegisterRequest;
import com.yeogong.demo.performance.dto.request.TicketInfoRequest;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.event.event.PerformanceAutoCompleteSyncEvent;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PerformanceRegisterServiceTest {

    @Mock private PerformancePort performancePort;
    @Mock private CrewInfoPort crewInfoPort;
    @Mock private PerformanceSeasonService seasonService;
    @Mock private GenrePort genrePort;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @InjectMocks private PerformanceRegisterService performanceRegisterService;

    private Performance savedPerf;
    private Member testMember;

    @BeforeEach
    void setUp() {
        savedPerf = buildPerformance(10L, false);
        testMember = mock(Member.class);
        lenient().when(genrePort.findByGenreType(GenreType.MUSICAL))
                .thenReturn(Optional.of(GenreEntity.of(GenreType.MUSICAL)));
    }

    // ════════════════════════════════════════════════════════════════
    //  일반 공연 등록
    // ════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("register 호출 시 Performance 저장, CrewInfo 저장, 첫 시즌 생성이 모두 수행된다")
    void register_savesAllEntitiesAndDelegates() {
        when(performancePort.save(any())).thenReturn(savedPerf);
        when(crewInfoPort.saveAll(anyList())).thenReturn(List.of());

        performanceRegisterService.register(buildRequest(2, "https://cdn.example.com/poster.jpg"), testMember);

        verify(performancePort).save(any(Performance.class));
        verify(crewInfoPort).saveAll(anyList());
        verify(seasonService).createSeason(
                eq(savedPerf), eq(1), any(), eq(100L), anyList(), anyList(), any());
        verify(seasonService).syncPerformanceSummary(savedPerf);
    }

    @Test
    @DisplayName("ticketOpenDate가 첫 회차와 같으면 IllegalArgumentException 발생 — 첫 회차보다 반드시 이전이어야 한다")
    void register_ticketOpenDateEqualsFirstTicketDate_throwsIllegalArgumentException() {
        PerformanceRegisterRequest request = buildRequest(0, null);
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        ReflectionTestUtils.setField(request, "enableDates", List.of(start, start.plusDays(7)));
        ReflectionTestUtils.setField(request, "ticketOpenDate", start);

        assertThatThrownBy(() -> performanceRegisterService.register(request, testMember))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("첫 회차 이전");
        verify(performancePort, never()).save(any());
    }

    @Test
    @DisplayName("일반 공연의 ticketOpenDate가 현재 시각 이전이면 IllegalArgumentException 발생")
    void register_ticketOpenDateInPast_throwsIllegalArgumentException() {
        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "ticketOpenDate", LocalDateTime.now().minusMinutes(1));

        assertThatThrownBy(() -> performanceRegisterService.register(request, testMember))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("현재 시각 이후");
        verify(performancePort, never()).save(any());
    }

    @Test
    @DisplayName("ticketOpenDate가 첫 회차보다 이르면 등록이 완료된다")
    void register_ticketOpenDateBeforeFirstTicketDate_succeeds() {
        when(performancePort.save(any())).thenReturn(savedPerf);
        PerformanceRegisterRequest request = buildRequest(0, null);
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        ReflectionTestUtils.setField(request, "enableDates", List.of(start, start.plusDays(7)));
        ReflectionTestUtils.setField(request, "ticketOpenDate", start.minusHours(1));

        performanceRegisterService.register(request, testMember);

        verify(seasonService).createSeason(
                eq(savedPerf), eq(1), any(), eq(100L), anyList(), anyList(), any());
    }

    @Test
    @DisplayName("register 성공 시 자동완성 Redis는 직접 쓰지 않고, 커밋 후 동기화되도록 PERFORMANCE_AUTOCOMPLETE_SYNC outbox를 적재한다")
    void register_publishesAutoCompleteSyncEvent() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        performanceRegisterService.register(buildRequest(0, null), testMember);

        verify(outboxEventPublisher).publish(OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC,
                new PerformanceAutoCompleteSyncEvent(savedPerf.getId()));
    }

    @Test
    @DisplayName("request의 posterImageUrl이 Performance에 posterUrl로 저장된다")
    void register_posterUrlFromRequest_setOnPerformance() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        String posterUrl = "https://cdn.example.com/poster.jpg";
        performanceRegisterService.register(buildRequest(0, posterUrl), testMember);

        verify(performancePort).save(argThat(p -> posterUrl.equals(p.getPosterUrl())));
    }

    @Test
    @DisplayName("posterImageUrl이 null이면 Performance가 null posterUrl로 저장된다")
    void register_nullPosterImageUrl_savedWithNullPosterUrl() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        performanceRegisterService.register(buildRequest(0, null), testMember);

        verify(performancePort).save(argThat(p -> p.getPosterUrl() == null));
    }

    @Test
    @DisplayName("크루의 profileImageUrl이 CrewInfo의 profileImage로 저장된다")
    @SuppressWarnings("unchecked")
    void register_crewProfileImageUrlFromRequest_setOnCrewInfo() {
        when(performancePort.save(any())).thenReturn(savedPerf);
        when(crewInfoPort.saveAll(anyList())).thenReturn(List.of());

        String crewUrl = "https://cdn.example.com/crew.jpg";
        PerformanceRegisterRequest request = buildRequest(0, null);
        CrewInfoRequest crewReq = buildCrewInfoRequest("크루A", crewUrl);
        ReflectionTestUtils.setField(request, "crewInfos", List.of(crewReq));

        performanceRegisterService.register(request, testMember);

        ArgumentCaptor<List<CrewInfo>> captor = ArgumentCaptor.forClass(List.class);
        verify(crewInfoPort).saveAll(captor.capture());
        assertThat(captor.getValue().get(0).getProfileImage()).isEqualTo(crewUrl);
    }

    @Test
    @DisplayName("크루의 profileImageUrl이 null이면 CrewInfo가 null profileImage로 저장된다")
    @SuppressWarnings("unchecked")
    void register_nullCrewProfileImageUrl_savedWithNullProfileImage() {
        when(performancePort.save(any())).thenReturn(savedPerf);
        when(crewInfoPort.saveAll(anyList())).thenReturn(List.of());

        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "crewInfos", List.of(buildCrewInfoRequest("크루A", null)));

        performanceRegisterService.register(request, testMember);

        ArgumentCaptor<List<CrewInfo>> captor = ArgumentCaptor.forClass(List.class);
        verify(crewInfoPort).saveAll(captor.capture());
        assertThat(captor.getValue().get(0).getProfileImage()).isNull();
    }

    @Test
    @DisplayName("task.md 6번 — 크루 등록 시 요청 리스트의 인덱스가 orderIndex로 그대로 채번된다")
    @SuppressWarnings("unchecked")
    void register_crews_orderIndexFollowsRequestListOrder() {
        when(performancePort.save(any())).thenReturn(savedPerf);
        when(crewInfoPort.saveAll(anyList())).thenReturn(List.of());

        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "crewInfos", List.of(
                buildCrewInfoRequest("크루A", null),
                buildCrewInfoRequest("크루B", null),
                buildCrewInfoRequest("크루C", null)));

        performanceRegisterService.register(request, testMember);

        ArgumentCaptor<List<CrewInfo>> captor = ArgumentCaptor.forClass(List.class);
        verify(crewInfoPort).saveAll(captor.capture());
        assertThat(captor.getValue()).extracting(CrewInfo::getOrderIndex).containsExactly(0, 1, 2);
    }

    @Test
    @DisplayName("회차 검증에 실패하면 IllegalArgumentException 발생 (공연·시즌 저장 전에 차단)")
    void register_enableDateOutOfRange_throwsAndBlocksTicketCreation() {
        doThrow(new IllegalArgumentException("공연 가능 날짜는 현재 시각 이후여야 합니다"))
                .when(seasonService).validateSeasonDates(isNull(), anyList(), any());

        assertThatThrownBy(() ->
                performanceRegisterService.register(buildRequestWithOutOfRangeDate(), testMember))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("현재 시각 이후");

        verify(performancePort, never()).save(any());
        verify(seasonService, never()).createSeason(any(), anyInt(), any(), any(), any(), any(), any());
        verify(outboxEventPublisher, never()).publish(eq(OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC), any());
    }

    @Test
    @DisplayName("공연 시작일·종료일은 입력 없이 회차의 가장 이른·늦은 날짜로 저장된다")
    void register_startAndEndDateFromEnableDates() {
        when(performancePort.save(any())).thenReturn(savedPerf);
        PerformanceRegisterRequest request = buildRequest(0, null);
        LocalDateTime first = LocalDateTime.now().plusDays(3);
        LocalDateTime last = LocalDateTime.now().plusDays(9);
        ReflectionTestUtils.setField(request, "enableDates", List.of(last, first));

        performanceRegisterService.register(request, testMember);

        verify(performancePort).save(argThat(p -> first.equals(p.getStart_date()) && last.equals(p.getEnd_date())));
    }

    @Test
    @DisplayName("예매 가능 일자가 첫 회차보다 늦으면 거부된다")
    void register_ticketOpenAfterFirstDate_throws() {
        PerformanceRegisterRequest request = buildRequest(0, null);
        LocalDateTime first = LocalDateTime.now().plusDays(3);
        ReflectionTestUtils.setField(request, "enableDates", List.of(first));
        ReflectionTestUtils.setField(request, "ticketOpenDate", first.plusDays(1));

        assertThatThrownBy(() -> performanceRegisterService.register(request, testMember))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("첫 회차 이전");
    }

    @Test
    @DisplayName("register 시 limitTime=30이 설정되면 Performance에 limitTime=30이 저장된다")
    void register_withLimitTime_persistsLimitTimeOnPerformance() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "limitTime", 30);

        performanceRegisterService.register(request, testMember);

        verify(performancePort).save(argThat(p -> Integer.valueOf(30).equals(p.getLimitTime())));
    }

    @Test
    @DisplayName("register 시 limitTime=null이면 Performance의 limitTime도 null이다")
    void register_withNullLimitTime_limitTimeRemainsNull() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        performanceRegisterService.register(buildRequest(0, null), testMember);

        assertThat(savedPerf.getLimitTime()).isNull();
    }

    @Test
    @DisplayName("register 시 save()에 전달된 Performance는 kopisId가 없다 (크리에이터 직접 등록)")
    void register_kopisIdNullBeforeSave() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        performanceRegisterService.register(buildRequest(0, null), testMember);

        verify(performancePort).save(argThat(p -> p.getKopisId() == null));
    }

    @Test
    @DisplayName("register 시 KOPIS 전송 on이면 극작가/단독판매/수상실적이 함께 저장된다")
    void register_kopisSendEnabled_persistsExtraInfo() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "kopisSendEnabled", true);
        ReflectionTestUtils.setField(request, "prfOriginator", "빅토르 위고");
        ReflectionTestUtils.setField(request, "singleSale", true);
        ReflectionTestUtils.setField(request, "awards", "작품상");

        performanceRegisterService.register(request, testMember);

        verify(performancePort).save(argThat(p -> p.isKopisSendEnabled()
                && "빅토르 위고".equals(p.getPrfOriginator())
                && Boolean.TRUE.equals(p.getSingleSale())
                && "작품상".equals(p.getAwards())));
    }

    @Test
    @DisplayName("register 시 kopisSendEnabled가 없으면 전송 off로 저장되고 추가 정보는 무시된다")
    void register_kopisSendEnabledNull_savedAsOffAndIgnoresExtraInfo() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "prfOriginator", "빅토르 위고");

        performanceRegisterService.register(request, testMember);

        verify(performancePort).save(argThat(p -> !p.isKopisSendEnabled() && p.getPrfOriginator() == null));
    }

    @Test
    @DisplayName("register 시 inquiryContent와 maxReservationPerPerson이 Performance에 저장된다")
    void register_withInquiryInfo_persistsBoth() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "inquiryContent", "02-1234-5678");
        ReflectionTestUtils.setField(request, "maxReservationPerPerson", 4);

        performanceRegisterService.register(request, testMember);

        verify(performancePort).save(argThat(p ->
                "02-1234-5678".equals(p.getInquiryContent()) &&
                Integer.valueOf(4).equals(p.getMaxReservationPerPerson())));
    }

    @Test
    @DisplayName("register 시 inquiryContent 미입력이면 null, maxReservationPerPerson은 기본값 1로 저장된다")
    void register_withoutInquiryInfo_nullInquiryAndDefaultMaxReservation() {
        when(performancePort.save(any())).thenReturn(savedPerf);

        performanceRegisterService.register(buildRequest(0, null), testMember);

        verify(performancePort).save(argThat(p ->
                p.getInquiryContent() == null &&
                Integer.valueOf(1).equals(p.getMaxReservationPerPerson())));
    }

    // ════════════════════════════════════════════════════════════════
    //  오픈런 공연 등록
    // ════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("오픈런 공연 등록")
    class OpenRunTests {

        private Performance openRunPerf;

        @BeforeEach
        void setUp() {
            openRunPerf = buildPerformance(20L, true);
            lenient().when(performancePort.save(any())).thenReturn(openRunPerf);
        }

        @Test
        @DisplayName("오픈런도 enableDates로 첫 시즌을 만들고 자동완성 동기화 outbox를 적재한다")
        void registerOpenRun_createsFirstSeason() {
            PerformanceRegisterRequest request = buildOpenRunRequest();

            performanceRegisterService.register(request, testMember);

            verify(seasonService).createSeason(
                    eq(openRunPerf), eq(1), any(), eq(100L), anyList(), anyList(), any());
            verify(outboxEventPublisher).publish(OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC,
                    new PerformanceAutoCompleteSyncEvent(openRunPerf.getId()));
        }

        @Test
        @DisplayName("오픈런 등록 시 isOpenRun=true인 Performance가 저장된다")
        void registerOpenRun_performanceFlagIsTrue() {
            performanceRegisterService.register(buildOpenRunRequest(), testMember);

            verify(performancePort).save(argThat(p -> Boolean.TRUE.equals(p.getIsOpenRun())));
        }

        @Test
        @DisplayName("오픈런도 enableDates가 없으면 거부된다")
        void registerOpenRun_withoutEnableDates_throws() {
            PerformanceRegisterRequest request = buildOpenRunRequest();
            ReflectionTestUtils.setField(request, "enableDates", null);

            assertThatThrownBy(() -> performanceRegisterService.register(request, testMember))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("공연 가능 날짜");
        }
    }

    @Test
    @DisplayName("비수집 장르(클래식 등)로는 공연을 등록할 수 없다 - 400, 저장하지 않음")
    void register_nonCollectedGenre_isRejected() {
        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "genres", List.of(GenreType.MUSICAL, GenreType.CLASSICAL));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> performanceRegisterService.register(request, testMember))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CLASSICAL");

        verify(performancePort, org.mockito.Mockito.never()).save(any(Performance.class));
    }

    @Test
    @DisplayName("FREE 장르는 직접 선택할 수 없다 - 400, 저장하지 않음")
    void register_freeGenreSelected_isRejected() {
        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "genres", List.of(GenreType.MUSICAL, GenreType.FREE));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> performanceRegisterService.register(request, testMember))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("FREE");

        verify(performancePort, org.mockito.Mockito.never()).save(any(Performance.class));
    }

    @Test
    @DisplayName("ticketInfos에 같은 ticketType이 두 번 있으면 IllegalArgumentException 발생, 저장 전 차단")
    void register_duplicateTicketType_throwsIllegalArgumentException() {
        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "ticketInfos", List.of(
                buildTicketInfoRequest(TicketType.NORMAL, 50000L),
                buildTicketInfoRequest(TicketType.NORMAL, 80000L)));

        assertThatThrownBy(() -> performanceRegisterService.register(request, testMember))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("티켓 타입은 공연당 하나씩만");
        verify(performancePort, never()).save(any());
    }

    @Test
    @DisplayName("enableDates에 완전히 같은 일시가 두 번 있으면 IllegalArgumentException 발생, 저장 전 차단")
    void register_duplicateEnableDate_throwsIllegalArgumentException() {
        PerformanceRegisterRequest request = buildRequest(0, null);
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        ReflectionTestUtils.setField(request, "enableDates", List.of(start.plusDays(3), start.plusDays(3)));

        assertThatThrownBy(() -> performanceRegisterService.register(request, testMember))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("같은 일시의 회차");
        verify(performancePort, never()).save(any());
    }

    @Test
    @DisplayName("같은 날짜라도 시각이 다른 회차는 중복이 아니라 등록된다")
    void register_sameDayDifferentTime_succeeds() {
        when(performancePort.save(any())).thenReturn(savedPerf);
        PerformanceRegisterRequest request = buildRequest(0, null);
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime day = start.plusDays(3).withHour(14).withMinute(0).withSecond(0).withNano(0);
        ReflectionTestUtils.setField(request, "enableDates", List.of(day, day.withHour(19)));

        performanceRegisterService.register(request, testMember);

        verify(seasonService).createSeason(
                eq(savedPerf), eq(1), any(), eq(100L), anyList(), anyList(), any());
    }

    @Test
    @DisplayName("티켓 최저가가 0원이면 서버가 FREE 장르를 붙인다")
    void register_minPriceZero_attachesFreeGenre() {
        when(performancePort.save(any())).thenReturn(savedPerf);
        when(genrePort.findByGenreType(GenreType.FREE))
                .thenReturn(Optional.of(GenreEntity.of(GenreType.FREE)));
        PerformanceRegisterRequest request = buildRequest(0, null);
        ReflectionTestUtils.setField(request, "ticketInfos", List.of(
                buildTicketInfoRequest(TicketType.NORMAL, 0L)));

        performanceRegisterService.register(request, testMember);

        org.mockito.ArgumentCaptor<Performance> captor = org.mockito.ArgumentCaptor.forClass(Performance.class);
        verify(performancePort).save(captor.capture());
        org.assertj.core.api.Assertions.assertThat(captor.getValue().getGenreAssociations())
                .extracting(ga -> ga.getGenre().getGenreType())
                .containsExactlyInAnyOrder(GenreType.MUSICAL, GenreType.FREE);
    }

    @Test
    @DisplayName("티켓 최저가가 0원이 아니면 FREE 장르는 붙지 않는다")
    void register_paid_noFreeGenre() {
        when(performancePort.save(any())).thenReturn(savedPerf);
        performanceRegisterService.register(buildRequest(0, null), testMember);

        org.mockito.ArgumentCaptor<Performance> captor = org.mockito.ArgumentCaptor.forClass(Performance.class);
        verify(performancePort).save(captor.capture());
        org.assertj.core.api.Assertions.assertThat(captor.getValue().getGenreAssociations())
                .extracting(ga -> ga.getGenre().getGenreType())
                .containsExactly(GenreType.MUSICAL);
    }

    // ── helpers ──────────────────────────────────────────────────────

    private PerformanceRegisterRequest buildRequest(int crewCount, String posterImageUrl) {
        LocalDateTime start = LocalDateTime.now().plusDays(1);

        PerformanceRegisterRequest request = new PerformanceRegisterRequest();
        ReflectionTestUtils.setField(request, "title", "테스트 공연");
        ReflectionTestUtils.setField(request, "venueName", "테스트 극장");
        ReflectionTestUtils.setField(request, "genres", List.of(GenreType.MUSICAL));
        ReflectionTestUtils.setField(request, "area", Area.SEOUL);
        ReflectionTestUtils.setField(request, "isOpenRun", false);
        ReflectionTestUtils.setField(request, "runTime", "120분");
        ReflectionTestUtils.setField(request, "ageLimit", 12);
        ReflectionTestUtils.setField(request, "synopsis", "시놉시스");
        ReflectionTestUtils.setField(request, "ticketLink", "http://ticket.test.com");
        ReflectionTestUtils.setField(request, "amount", 100L);
        ReflectionTestUtils.setField(request, "posterImageUrl", posterImageUrl);
        ReflectionTestUtils.setField(request, "enableDates", List.of(start.plusDays(3), start.plusDays(7)));
        ReflectionTestUtils.setField(request, "ticketInfos", List.of(
                buildTicketInfoRequest(TicketType.NORMAL, 50000L)
        ));
        ReflectionTestUtils.setField(request, "inquiryContent", null);
        ReflectionTestUtils.setField(request, "maxReservationPerPerson", 1);

        if (crewCount > 0) {
            List<CrewInfoRequest> crews = new java.util.ArrayList<>();
            for (int i = 0; i < crewCount; i++) crews.add(buildCrewInfoRequest("크루" + i, null));
            ReflectionTestUtils.setField(request, "crewInfos", crews);
        }

        return request;
    }

    private PerformanceRegisterRequest buildOpenRunRequest() {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        PerformanceRegisterRequest request = new PerformanceRegisterRequest();
        ReflectionTestUtils.setField(request, "title", "오픈런 공연");
        ReflectionTestUtils.setField(request, "venueName", "소극장");
        ReflectionTestUtils.setField(request, "genres", List.of(GenreType.MUSICAL));
        ReflectionTestUtils.setField(request, "area", Area.SEOUL);
        ReflectionTestUtils.setField(request, "isOpenRun", true);
        ReflectionTestUtils.setField(request, "runTime", "90분");
        ReflectionTestUtils.setField(request, "ageLimit", 8);
        ReflectionTestUtils.setField(request, "synopsis", "시놉시스");
        ReflectionTestUtils.setField(request, "amount", 100L);
        ReflectionTestUtils.setField(request, "inquiryContent", "02-0000-0000");
        ReflectionTestUtils.setField(request, "maxReservationPerPerson", 2);
        ReflectionTestUtils.setField(request, "ticketInfos", List.of(
                buildTicketInfoRequest(TicketType.NORMAL, 30000L)
        ));
        ReflectionTestUtils.setField(request, "enableDates",
                List.of(start.plusDays(7), start.plusDays(14), start.plusDays(21)));
        return request;
    }

    private PerformanceRegisterRequest buildRequestWithOutOfRangeDate() {
        LocalDateTime start = LocalDateTime.now().plusDays(10);

        PerformanceRegisterRequest request = new PerformanceRegisterRequest();
        ReflectionTestUtils.setField(request, "title", "테스트 공연");
        ReflectionTestUtils.setField(request, "venueName", "테스트 극장");
        ReflectionTestUtils.setField(request, "genres", List.of(GenreType.MUSICAL));
        ReflectionTestUtils.setField(request, "area", Area.SEOUL);
        ReflectionTestUtils.setField(request, "isOpenRun", false);
        ReflectionTestUtils.setField(request, "runTime", "120분");
        ReflectionTestUtils.setField(request, "ageLimit", 0);
        ReflectionTestUtils.setField(request, "synopsis", "시놉시스");
        ReflectionTestUtils.setField(request, "ticketLink", "http://ticket.test.com");
        ReflectionTestUtils.setField(request, "amount", 100L);
        ReflectionTestUtils.setField(request, "enableDates", List.of(LocalDateTime.now().plusDays(1)));
        ReflectionTestUtils.setField(request, "ticketInfos", List.of(
                buildTicketInfoRequest(TicketType.NORMAL, 50000L)
        ));
        return request;
    }

    private TicketInfoRequest buildTicketInfoRequest(TicketType type, Long price) {
        TicketInfoRequest req = new TicketInfoRequest();
        ReflectionTestUtils.setField(req, "ticketType", type);
        ReflectionTestUtils.setField(req, "price", price);
        return req;
    }

    private CrewInfoRequest buildCrewInfoRequest(String name, String profileImageUrl) {
        CrewInfoRequest req = new CrewInfoRequest();
        ReflectionTestUtils.setField(req, "name", name);
        ReflectionTestUtils.setField(req, "castStaff", CastStaff.CAST);
        ReflectionTestUtils.setField(req, "profileImageUrl", profileImageUrl);
        return req;
    }

    private Performance buildPerformance(Long id, boolean isOpenRun) {
        Performance perf = Performance.builder()
                .title(isOpenRun ? "오픈런 공연" : "테스트 공연")
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(1))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(isOpenRun)
                .ticketLinks(List.of("http://ticket.test.com"))
                .build();
        ReflectionTestUtils.setField(perf, "id", id);
        return perf;
    }
}

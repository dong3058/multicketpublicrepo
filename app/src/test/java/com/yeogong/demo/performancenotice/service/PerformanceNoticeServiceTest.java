package com.yeogong.demo.performancenotice.service;

import com.yeogong.demo.alarm.port.AlarmHistoryPort;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.performancenotice.port.PerformanceNoticePort;
import com.yeogong.demo.exception.AccessForbiddenException;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performancenotice.PerformanceNotice;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeCreateRequest;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeCursorResponse;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeItemDto;
import com.yeogong.demo.performancenotice.dto.PerformanceNoticeUpdateRequest;
import com.yeogong.demo.ticket.entity.TicketDate;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link PerformanceNoticeService} 단위 테스트 — 작성자 검증(@IsWriter)은 AOP라 여기서는 다루지 않고,
 * 서비스 본문의 분기(공연·회차 검증, outbox 발행, 관객 열람 권한)만 검증한다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PerformanceNoticeServiceTest {

    private static final Long PERFORMANCE_ID = 1L;
    private static final Long TICKET_DATE_ID = 10L;
    private static final Long NOTICE_ID = 100L;
    private static final Long MEMBER_ID = 7L;

    @Mock private PerformanceNoticePort performanceNoticePort;
    @Mock private PerformancePort performancePort;
    @Mock private TicketDatePort ticketDatePort;
    @Mock private MemberService memberService;
    @Mock private AlarmHistoryPort alarmHistoryPort;

    @InjectMocks
    private PerformanceNoticeService service;

    private Performance performance;

    @BeforeEach
    void setUp() {
        performance = mock(Performance.class);
        when(performance.getId()).thenReturn(PERFORMANCE_ID);
        when(performance.getTitle()).thenReturn("테스트 공연");
        when(performance.isDeleted()).thenReturn(false);
        when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.of(performance));
        when(performanceNoticePort.save(any(PerformanceNotice.class))).thenAnswer(inv -> {
            PerformanceNotice n = inv.getArgument(0);
            ReflectionTestUtils.setField(n, "id", NOTICE_ID);
            return n;
        });
    }

    @Nested
    @DisplayName("create")
    class Create {

        @Test
        @DisplayName("공연 전체 대상 — 회차 없이 저장하고 알림 이벤트를 outbox에 발행한다")
        void wholePerformance() {
            PerformanceNoticeItemDto dto = service.create(PERFORMANCE_ID, createRequest("제목", "본문", null));

            assertThat(dto.noticeId()).isEqualTo(NOTICE_ID);
            assertThat(dto.ticketDateId()).isNull();
            assertThat(dto.ticketDateEnableDate()).isNull();
            verify(ticketDatePort, never()).findByIdAndPerformanceId(anyLong(), anyLong());

            verify(alarmHistoryPort).publishPerformanceNoticeAlarms(NOTICE_ID, PERFORMANCE_ID, null, "[테스트 공연] 새 공지", "제목");
        }

        @Test
        @DisplayName("회차 대상 — 회차 id와 등록 시점 회차 일시를 함께 저장하고, 이벤트에 회차 id를 싣는다")
        void singleSession() {
            LocalDateTime enableDate = LocalDateTime.of(2026, 12, 3, 19, 30);
            TicketDate ticketDate = mock(TicketDate.class);
            when(ticketDate.getId()).thenReturn(TICKET_DATE_ID);
            when(ticketDate.getEnableDate()).thenReturn(enableDate);
            when(ticketDate.isDeleted()).thenReturn(false);
            when(ticketDatePort.findByIdAndPerformanceId(TICKET_DATE_ID, PERFORMANCE_ID))
                    .thenReturn(Optional.of(ticketDate));

            PerformanceNoticeItemDto dto = service.create(PERFORMANCE_ID, createRequest("제목", "본문", TICKET_DATE_ID));

            assertThat(dto.ticketDateId()).isEqualTo(TICKET_DATE_ID);
            assertThat(dto.ticketDateEnableDate()).isEqualTo(enableDate);
            verify(alarmHistoryPort).publishPerformanceNoticeAlarms(NOTICE_ID, PERFORMANCE_ID, TICKET_DATE_ID, "[테스트 공연] 새 공지", "제목");
        }

        @Test
        @DisplayName("다른 공연의 회차(또는 없는 회차)면 400, 저장·발행하지 않는다")
        void foreignTicketDate() {
            when(ticketDatePort.findByIdAndPerformanceId(TICKET_DATE_ID, PERFORMANCE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.create(PERFORMANCE_ID, createRequest("제목", "본문", TICKET_DATE_ID)))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(performanceNoticePort, never()).save(any());
            verify(alarmHistoryPort, never()).publishPerformanceNoticeAlarms(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("삭제된 회차면 400")
        void deletedTicketDate() {
            TicketDate ticketDate = mock(TicketDate.class);
            when(ticketDate.isDeleted()).thenReturn(true);
            when(ticketDatePort.findByIdAndPerformanceId(TICKET_DATE_ID, PERFORMANCE_ID))
                    .thenReturn(Optional.of(ticketDate));

            assertThatThrownBy(() -> service.create(PERFORMANCE_ID, createRequest("제목", "본문", TICKET_DATE_ID)))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(alarmHistoryPort, never()).publishPerformanceNoticeAlarms(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("없는 공연이면 404")
        void performanceNotFound() {
            when(performancePort.findById(PERFORMANCE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.create(PERFORMANCE_ID, createRequest("제목", "본문", null)))
                    .isInstanceOf(ResourceNotFoundException.class);
            verify(alarmHistoryPort, never()).publishPerformanceNoticeAlarms(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("삭제된 공연이면 404")
        void deletedPerformance() {
            when(performance.isDeleted()).thenReturn(true);

            assertThatThrownBy(() -> service.create(PERFORMANCE_ID, createRequest("제목", "본문", null)))
                    .isInstanceOf(ResourceNotFoundException.class);
            verify(performanceNoticePort, never()).save(any());
        }
    }

    @Nested
    @DisplayName("update / delete")
    class UpdateDelete {

        @Test
        @DisplayName("수정은 제목·본문만 바꾸고 알림을 다시 보내지 않는다")
        void update_noNotification() {
            PerformanceNotice notice = existingNotice();
            when(performanceNoticePort.findById(NOTICE_ID)).thenReturn(Optional.of(notice));

            PerformanceNoticeItemDto dto = service.update(NOTICE_ID, updateRequest("새 제목", "새 본문"));

            assertThat(dto.title()).isEqualTo("새 제목");
            assertThat(dto.content()).isEqualTo("새 본문");
            assertThat(dto.ticketDateId()).isEqualTo(TICKET_DATE_ID);
            verify(alarmHistoryPort, never()).publishPerformanceNoticeAlarms(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("없는 공지 수정은 404")
        void update_notFound() {
            when(performanceNoticePort.findById(NOTICE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.update(NOTICE_ID, updateRequest("t", "c")))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("삭제는 행을 그대로 지운다(하드 삭제)")
        void delete_hard() {
            PerformanceNotice notice = existingNotice();
            when(performanceNoticePort.findById(NOTICE_ID)).thenReturn(Optional.of(notice));

            service.delete(NOTICE_ID);

            verify(performanceNoticePort).delete(notice);
        }
    }

    @Nested
    @DisplayName("관객 조회 — SUCCESS 주문 보유자만")
    class Audience {

        @Test
        @DisplayName("SUCCESS 주문이 있으면 목록을 돌려준다")
        void list_allowed() {
            loginAs(MEMBER_ID);
            when(performanceNoticePort.hasSuccessOrder(MEMBER_ID, PERFORMANCE_ID)).thenReturn(true);
            PerformanceNoticeCursorResponse page = new PerformanceNoticeCursorResponse(List.of(), false);
            when(performanceNoticePort.getList(PERFORMANCE_ID, 5L)).thenReturn(page);

            assertThat(service.getList(PERFORMANCE_ID, 5L)).isSameAs(page);
        }

        @Test
        @DisplayName("SUCCESS 주문이 없으면 403, 목록 쿼리를 실행하지 않는다")
        void list_forbidden() {
            loginAs(MEMBER_ID);
            when(performanceNoticePort.hasSuccessOrder(MEMBER_ID, PERFORMANCE_ID)).thenReturn(false);

            assertThatThrownBy(() -> service.getList(PERFORMANCE_ID, null))
                    .isInstanceOf(AccessForbiddenException.class);
            verify(performanceNoticePort, never()).getList(any(), any());
        }

        @Test
        @DisplayName("비로그인(회원 null)이면 403")
        void list_anonymous() {
            when(memberService.securityMemberRead()).thenReturn(null);

            assertThatThrownBy(() -> service.getList(PERFORMANCE_ID, null))
                    .isInstanceOf(AccessForbiddenException.class);
        }

        @Test
        @DisplayName("상세는 공지가 속한 공연 기준으로 권한을 본다")
        void detail_checksNoticePerformance() {
            PerformanceNotice notice = existingNotice();
            when(performanceNoticePort.findById(NOTICE_ID)).thenReturn(Optional.of(notice));
            loginAs(MEMBER_ID);
            when(performanceNoticePort.hasSuccessOrder(MEMBER_ID, PERFORMANCE_ID)).thenReturn(true);

            PerformanceNoticeItemDto dto = service.getDetail(NOTICE_ID);

            assertThat(dto.noticeId()).isEqualTo(NOTICE_ID);
            verify(performanceNoticePort).hasSuccessOrder(MEMBER_ID, PERFORMANCE_ID);
        }

        @Test
        @DisplayName("상세 — SUCCESS 주문이 없으면 403")
        void detail_forbidden() {
            when(performanceNoticePort.findById(NOTICE_ID)).thenReturn(Optional.of(existingNotice()));
            loginAs(MEMBER_ID);
            when(performanceNoticePort.hasSuccessOrder(MEMBER_ID, PERFORMANCE_ID)).thenReturn(false);

            assertThatThrownBy(() -> service.getDetail(NOTICE_ID))
                    .isInstanceOf(AccessForbiddenException.class);
        }
    }

    // ───────── 헬퍼 ─────────

    private void loginAs(Long memberId) {
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(memberId);
        when(memberService.securityMemberRead()).thenReturn(member);
    }

    private PerformanceNotice existingNotice() {
        PerformanceNotice notice = PerformanceNotice.builder()
                .performance(performance)
                .ticketDateId(TICKET_DATE_ID)
                .ticketDateEnableDate(LocalDateTime.of(2026, 12, 3, 19, 30))
                .title("제목")
                .content("본문")
                .build();
        ReflectionTestUtils.setField(notice, "id", NOTICE_ID);
        return notice;
    }

    private PerformanceNoticeCreateRequest createRequest(String title, String content, Long ticketDateId) {
        PerformanceNoticeCreateRequest req = new PerformanceNoticeCreateRequest();
        ReflectionTestUtils.setField(req, "title", title);
        ReflectionTestUtils.setField(req, "content", content);
        ReflectionTestUtils.setField(req, "ticketDateId", ticketDateId);
        return req;
    }

    private PerformanceNoticeUpdateRequest updateRequest(String title, String content) {
        PerformanceNoticeUpdateRequest req = new PerformanceNoticeUpdateRequest();
        ReflectionTestUtils.setField(req, "title", title);
        ReflectionTestUtils.setField(req, "content", content);
        return req;
    }
}

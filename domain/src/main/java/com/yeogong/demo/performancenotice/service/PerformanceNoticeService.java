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
import com.yeogong.demo.util.ContentType;
import com.yeogong.demo.util.annotation.IsWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공연 공지. 작성·수정·삭제·작성자 조회는 그 공연을 직접 등록한 창작자만({@link IsWriter}), 관객 조회는 그 공연의
 * 결제완료 주문이 있는 회원만 할 수 있다. 최초 등록 때만 대상 예매자에게 FCM 알림을 보낸다(outbox 경유).
 */
@Service
@RequiredArgsConstructor
public class PerformanceNoticeService {

    private final PerformanceNoticePort performanceNoticePort;
    private final PerformancePort performancePort;
    private final TicketDatePort ticketDatePort;
    private final MemberService memberService;
    private final AlarmHistoryPort alarmHistoryPort;

    // ───────── 창작자 ─────────

    // @IsWriter가 performanceId의 작성자인지 먼저 확인한다 — 작성자가 없는 KOPIS 수집 공연은 여기서 403으로 막힌다.
    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional
    public PerformanceNoticeItemDto create(Long performanceId, PerformanceNoticeCreateRequest request) {
        Performance performance = performancePort.findById(performanceId)
                .orElseThrow(() -> new ResourceNotFoundException("없는 공연입니다"));
        if (performance.isDeleted()) {
            throw new ResourceNotFoundException("삭제된 공연입니다");
        }

        TicketDate ticketDate = null;
        if (request.getTicketDateId() != null) {
            ticketDate = ticketDatePort.findByIdAndPerformanceId(request.getTicketDateId(), performanceId)
                    .filter(td -> !td.isDeleted())
                    .orElseThrow(() -> new IllegalArgumentException("이 공연의 회차가 아닙니다. ticketDateId=" + request.getTicketDateId()));
        }

        PerformanceNotice notice = performanceNoticePort.save(PerformanceNotice.builder()
                .performance(performance)
                .ticketDateId(ticketDate != null ? ticketDate.getId() : null)
                .ticketDateEnableDate(ticketDate != null ? ticketDate.getEnableDate() : null)
                .title(request.getTitle())
                .content(request.getContent())
                .build());

        // 수신자를 발송(소비) 시점이 아니라 지금 기준으로 고정해 한 명당 outbox 한 행씩 적재한다 — 소비측이 한 명씩 보내고
        // 그 사람 것만 다시 보낼 수 있게 하기 위해서다. 그 사이 주문 취소·알림 설정 변경은 반영되지 않는다.
        alarmHistoryPort.publishPerformanceNoticeAlarms(notice.getId(), performanceId, notice.getTicketDateId(),
                "[" + performance.getTitle() + "] 새 공지", notice.getTitle());

        return PerformanceNoticeItemDto.from(notice);
    }

    // 수정은 알림을 다시 보내지 않는다.
    @IsWriter(provideContentType = ContentType.PERFORMANCE_NOTICE)
    @Transactional
    public PerformanceNoticeItemDto update(Long noticeId, PerformanceNoticeUpdateRequest request) {
        PerformanceNotice notice = findNotice(noticeId);
        notice.update(request.getTitle(), request.getContent());
        performanceNoticePort.flush(); // updateDate를 응답에 반영
        return PerformanceNoticeItemDto.from(notice);
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE_NOTICE)
    @Transactional
    public void delete(Long noticeId) {
        performanceNoticePort.delete(findNotice(noticeId));
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE)
    @Transactional(readOnly = true)
    public PerformanceNoticeCursorResponse getListForWriter(Long performanceId, Long cursorId) {
        return performanceNoticePort.getList(performanceId, cursorId);
    }

    @IsWriter(provideContentType = ContentType.PERFORMANCE_NOTICE)
    @Transactional(readOnly = true)
    public PerformanceNoticeItemDto getDetailForWriter(Long noticeId) {
        return PerformanceNoticeItemDto.from(findNotice(noticeId));
    }

    // ───────── 관객 ─────────

    @Transactional(readOnly = true)
    public PerformanceNoticeCursorResponse getList(Long performanceId, Long cursorId) {
        assertHasSuccessOrder(performanceId);
        return performanceNoticePort.getList(performanceId, cursorId);
    }

    @Transactional(readOnly = true)
    public PerformanceNoticeItemDto getDetail(Long noticeId) {
        PerformanceNotice notice = findNotice(noticeId);
        assertHasSuccessOrder(notice.getPerformance().getId());
        return PerformanceNoticeItemDto.from(notice);
    }

    private PerformanceNotice findNotice(Long noticeId) {
        return performanceNoticePort.findById(noticeId)
                .orElseThrow(() -> new ResourceNotFoundException("없는 공지입니다"));
    }

    private void assertHasSuccessOrder(Long performanceId) {
        Member member = memberService.securityMemberRead();
        if (member == null || !performanceNoticePort.hasSuccessOrder(member.getId(), performanceId)) {
            throw new AccessForbiddenException("이 공연을 예매한 회원만 공지를 볼 수 있습니다");
        }
    }
}

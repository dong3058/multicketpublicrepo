package com.yeogong.demo.inquiry;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.inquiry.port.InquiryPort;
import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.admin.dto.AdminMemberResponse;
import com.yeogong.demo.admin.dto.AdminPerformanceDetailResponse;
import com.yeogong.demo.event.event.InquiryCreatedSlackEvent;
import com.yeogong.demo.event.event.MemberRejectedMailEvent;
import com.yeogong.demo.inquiry.dto.InquiryCreateRequest;
import com.yeogong.demo.inquiry.dto.InquiryDetailResponse;
import com.yeogong.demo.inquiry.dto.InquiryListRequest;
import com.yeogong.demo.inquiry.dto.InquiryListResponse;
import com.yeogong.demo.inquiry.dto.InquiryUpdateRequest;
import com.yeogong.demo.inquiry.service.InquiryStatusTransitionService;
import com.yeogong.demo.member.domain.FreezeReason;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.member.service.MemberStatusTransitionService;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.ticket.dto.TicketAccountResponse;
import com.yeogong.demo.ticket.service.TicketAccountService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class InquiryService {

    private final InquiryPort inquiryPort;
    private final MemberService memberService;
    private final MemberPort memberPort;
    private final MemberStatusTransitionService memberStatusTransitionService;
    private final InquiryStatusTransitionService inquiryStatusTransitionService;
    private final PerformancePort performancePort;
    private final TicketAccountService ticketAccountService;
    private final PerformanceUpdateService performanceUpdateService;
    private final OutboxEventPublisher outboxEventPublisher;
    private final MemberCacheRefresher memberCacheRefresher;

    @Transactional
    public void create(InquiryCreateRequest request) {
        Member writer = memberService.securityMemberRead();
        createWithWriter(writer, request.getInquiryType(), request.getInquiryRefId(),
                request.getTitle(), request.getDescription());
    }

    /**
     * 문의 생성 본체 — Inquiry 저장까지만 이 트랜잭션이 처리하고, 관리자 Slack 알림(외부 API 호출)은
     * outbox 이벤트로 적재해 CDC → RabbitMQ를 거쳐 비동기로 보낸다({@code
     * RabbitMqManager.processOutboxEvent}의 INQUIRY_CREATED_SLACK 분기). Slack 웹훅은 동기 호출이라
     * 예전처럼 이 트랜잭션 안에서 직접 호출하면 Slack 응답 지연/장애가 DB 커넥션을 그대로 붙잡는다 —
     * 실패해도 문의 생성 자체를 막을 이유가 없는 순수 알림이라 이 패턴에 잘 맞는다.
     */
    @Transactional
    public Inquiry createWithWriter(Member writer, InquiryType type, Long refId, String title, String description) {
        Inquiry inquiry = inquiryPort.save(new Inquiry(writer, title, description, type, refId));
        outboxEventPublisher.publish(OutboxEventType.INQUIRY_CREATED_SLACK, new InquiryCreatedSlackEvent(
                inquiry.getId(), type, title, writer.getNickName(), writer.getEmail(), refId, LocalDateTime.now()));
        return inquiry;
    }

    @Transactional(readOnly = true)
    public InquiryListResponse getAdminList(InquiryListRequest request) {
        return inquiryPort.getList(request);
    }

    @Transactional(readOnly = true)
    public InquiryDetailResponse getAdminDetail(Long id) {
        Inquiry inquiry = findById(id);
        Object refDetail = resolveRefDetail(inquiry);
        return InquiryDetailResponse.of(inquiry, refDetail);
    }

    private Object resolveRefDetail(Inquiry inquiry) {
        if (inquiry.getInquiryRefId() == null) return null;
        return switch (inquiry.getInquiryType()) {
            case MEMBER_STATUS -> {
                Member member = memberPort.findById(inquiry.getInquiryRefId())
                        .orElseThrow(() -> new ResourceNotFoundException("연관 회원을 찾을 수 없습니다. id=" + inquiry.getInquiryRefId()));
                yield new AdminMemberResponse(member);
            }
            case PERFORMANCE_CHECK, PERFORMANCE_DUPLICATE -> {
                Performance performance = performancePort.findPerformanceById(inquiry.getInquiryRefId());
                if (performance.isKopisLinked()) {
                    // KOPIS 공연: 자체 티켓 데이터 없음
                    yield AdminPerformanceDetailResponse.of(
                            performance,
                            TicketAccountResponse.of(performance.getId()),
                            java.util.List.of(),
                            ticketAccountService.findCurrentSeasonAmount(performance));
                }
                TicketAccountResponse ticketAccount = ticketAccountService.getTicketAccountByPerformanceId(inquiry.getInquiryRefId());
                java.util.List<TicketDateDto> ticketDates = ticketAccountService.getTicketDatesByPerformanceId(inquiry.getInquiryRefId());
                yield AdminPerformanceDetailResponse.of(performance, ticketAccount, ticketDates,
                        ticketAccountService.findCurrentSeasonAmount(performance));
            }
            case GENERAL -> null;
        };
    }

    /**
     * 문의를 COMPLETE(승인) 또는 REJECT(반려)한다.
     *
     * <p>문의 자체의 상태 전이({@link InquiryStatusTransitionService})를 먼저 검증·반영한 뒤 유형별
     * 부수효과를 수행한다 — 순서를 이렇게 둔 이유는 이미 COMPLETED/REJECTED로 종료된 문의를 다시
     * 처리하려는 요청을 부수효과 실행 전에 막기 위해서다. 특히 REJECT + MEMBER_STATUS는 회원 row를
     * 삭제하므로, 이 가드가 없으면 같은 문의를 재처리할 때마다 삭제 시도가 반복될 수 있다.</p>
     *
     * <p>응답 내용·응답자·응답일자는 이 처리(handleComplete/handleReject) 시점에 함께 문의 객체에
     * 기록된다({@link Inquiry#recordResponse}) — 별도 이력 테이블 없이 문의 자체를 감사 기록으로
     * 겸한다. 응답자는 이 요청을 처리하는 관리자({@link MemberService#securityMemberRead()}), 응답일자는
     * 처리 시각이며, 응답 내용은 {@link InquiryUpdateRequest#getResponseContent()}로 매 요청 필수값이다.</p>
     */
    @Transactional
    public void updateInquiry(Long id, InquiryUpdateRequest request) {
        Inquiry inquiry = findById(id);
        InquiryEvent event = request.getEvent();

        inquiryStatusTransitionService.transition(inquiry, event);

        Member admin = memberService.securityMemberRead();
        inquiry.recordResponse(admin, request.getResponseContent());

        switch (event) {
            case COMPLETE -> handleComplete(inquiry, request);
            case REJECT -> handleReject(inquiry, request);
        }
    }

    private void handleComplete(Inquiry inquiry, InquiryUpdateRequest request) {
        switch (inquiry.getInquiryType()) {
            case MEMBER_STATUS -> {
                if (request.getMemberEvent() == null) {
                    throw new IllegalArgumentException("MEMBER_STATUS 처리 시 memberEvent 값이 필요합니다.");
                }
                Member member = memberPort.findById(inquiry.getInquiryRefId())
                        .orElseThrow(() -> new ResourceNotFoundException("연관 회원을 찾을 수 없습니다. id=" + inquiry.getInquiryRefId()));
                memberStatusTransitionService.transition(member, request.getMemberEvent());
                if (request.getMemberEvent() == MemberEvent.FREEZE) {
                    member.recordFreeze(FreezeReason.ADMIN);
                }
                memberCacheRefresher.refreshAfterCommit(member.getId());
            }
            case PERFORMANCE_CHECK, PERFORMANCE_DUPLICATE -> {
                if (inquiry.getInquiryRefId() == null) {
                    throw new IllegalArgumentException("처리할 공연 ID가 없습니다. inquiryId=" + inquiry.getId());
                }
                performanceUpdateService.deletePerformance(inquiry.getInquiryRefId());
            }
            case GENERAL -> {}
        }
    }

    /**
     * MEMBER_STATUS 반려는 대상 회원 row를 하드 삭제한다 — creator 가입 심사 반려는 재신청 여지 없이
     * 완전히 정리한다는 정책이다. 문의 생성 시점엔 회원이 PENDING이었더라도(가입 시 자동 생성되는
     * 유일한 경로) 처리 시점 사이에 다른 경로로 상태가 바뀌었을 수 있으므로, 삭제 직전에 반드시
     * PENDING인지 다시 확인한다 — 이미 승인되어 실사용 중인(주문·즐겨찾기 등 실데이터가 있는) 계정을
     * 잘못된/오래된 문의 처리로 삭제해버리는 사고를 막기 위해서다.
     *
     * <p>삭제 전에 email/닉네임/이메일 알림 수신 설정을 미리 뽑아 {@link MemberRejectedMailEvent}로
     * outbox에 적재한다({@link OutboxEventPublisher}) — 삭제된 뒤에는 더 이상 회원 row를 조회할 수
     * 없어 이메일 알림 수신 여부도 이 시점에 함께 읽어둬야 하고, 실제 발송은 이 트랜잭션이 커밋된
     * 뒤 CDC → RabbitMQ를 거쳐서만 이뤄져야 하기 때문이다(반려 자체가 롤백되면 outbox row도
     * 커밋되지 않아 메일도 나가지 않는다).</p>
     *
     * <p>{@code inquiry.member_id}는 {@code ON DELETE CASCADE} 없이 {@code member(id)}를 참조하므로
     * (`009-add-inquiry-table.sql`), 이 문의 row가 REJECTED로 남아있는 채로 회원을 삭제해도 FK
     * 위반이 나지 않는다 — PENDING 회원은 로그인 자체가 막혀 있어 주문·즐겨찾기 등 다른 FK로
     * 참조되는 실사용 데이터가 애초에 생길 수 없기 때문이다.</p>
     */
    private void handleReject(Inquiry inquiry, InquiryUpdateRequest request) {
        switch (inquiry.getInquiryType()) {
            case MEMBER_STATUS -> {
                if (request.getRejectReason() == null || request.getRejectReason().isBlank()) {
                    throw new IllegalArgumentException("MEMBER_STATUS 반려 처리 시 rejectReason 값이 필요합니다.");
                }
                Member member = memberPort.findById(inquiry.getInquiryRefId())
                        .orElseThrow(() -> new ResourceNotFoundException("연관 회원을 찾을 수 없습니다. id=" + inquiry.getInquiryRefId()));
                if (member.getMemberStatus() != MemberStatus.PENDING) {
                    throw new IllegalArgumentException(
                            "PENDING 상태가 아닌 회원은 문의 반려로 삭제할 수 없습니다. id=" + member.getId()
                                    + ", status=" + member.getMemberStatus());
                }
                String email = member.getEmail();
                String nickName = member.getNickName();
                boolean emailNotificationEnabled = member.getEmailNotificationEnabled();
                memberPort.delete(member);
                memberCacheRefresher.refreshAfterCommit(member.getId());
                outboxEventPublisher.publish(OutboxEventType.MEMBER_REJECTED_MAIL,
                        new MemberRejectedMailEvent(email, nickName, request.getRejectReason(), emailNotificationEnabled));
            }
            case PERFORMANCE_CHECK, PERFORMANCE_DUPLICATE, GENERAL -> {}
        }
    }

    @Transactional(readOnly = true)
    public InquiryListResponse getMyList(InquiryListRequest request) {
        Member writer = memberService.securityMemberRead();
        return inquiryPort.getListByWriter(request, writer.getId());
    }

    @Transactional(readOnly = true)
    public InquiryDetailResponse getMyDetail(Long id) {
        Member writer = memberService.securityMemberRead();
        Inquiry inquiry = findById(id);
        inquiry.assertWrittenBy(writer.getId());
        return InquiryDetailResponse.from(inquiry);
    }

    private Inquiry findById(Long id) {
        return inquiryPort.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 문의입니다. id=" + id));
    }
}

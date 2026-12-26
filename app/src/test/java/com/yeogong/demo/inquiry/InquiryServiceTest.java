package com.yeogong.demo.inquiry;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.inquiry.port.InquiryPort;
import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.event.event.InquiryCreatedSlackEvent;
import com.yeogong.demo.event.event.MemberRejectedMailEvent;
import com.yeogong.demo.inquiry.dto.InquiryCreateRequest;
import com.yeogong.demo.inquiry.dto.InquiryDetailResponse;
import com.yeogong.demo.inquiry.dto.InquiryListRequest;
import com.yeogong.demo.inquiry.dto.InquiryListResponse;
import com.yeogong.demo.inquiry.dto.InquiryUpdateRequest;
import com.yeogong.demo.inquiry.exception.InvalidInquiryStatusTransitionException;
import com.yeogong.demo.inquiry.service.InquiryStatusTransitionService;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.member.service.MemberStatusTransitionService;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.ticket.dto.TicketAccountResponse;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.ticket.service.TicketAccountService;
import com.yeogong.demo.event.event.MemberUpdateEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InquiryServiceTest {

    @Mock private InquiryPort inquiryPort;
    @Mock private MemberService memberService;
    @Mock private MemberPort memberPort;
    @Mock private MemberStatusTransitionService memberStatusTransitionService;
    @Mock private InquiryStatusTransitionService inquiryStatusTransitionService;
    @Mock private PerformancePort performancePort;
    @Mock private TicketAccountService ticketAccountService;
    @Mock private PerformanceUpdateService performanceUpdateService;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private MemberCacheRefresher memberCacheRefresher;

    @InjectMocks private InquiryService inquiryService;

    // ════════════════════════════════════════════════════════════════════
    //  create — 보안 컨텍스트 작성자로 문의 생성
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("create — 보안 컨텍스트 작성자로 문의 생성")
    class CreateTests {

        @Test
        @DisplayName("securityMemberRead로 작성자를 읽어 문의를 저장한다")
        void create_readsWriterFromSecurityContext() {
            Member writer = buildMember(1L, "크리에이터", "creator@test.com");
            InquiryCreateRequest request = buildRequest("제목", "내용", InquiryType.GENERAL, null);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.save(any())).thenAnswer(inv -> {
                Inquiry i = inv.getArgument(0);
                ReflectionTestUtils.setField(i, "id", 10L);
                return i;
            });

            inquiryService.create(request);

            verify(memberService).securityMemberRead();
            verify(inquiryPort).save(argThat(i ->
                    i.getWriter().equals(writer) &&
                    "제목".equals(i.getTitle()) &&
                    "내용".equals(i.getDescription()) &&
                    i.getInquiryType() == InquiryType.GENERAL &&
                    i.getInquiryStatus() == InquiryStatus.PENDING
            ));
        }

        @Test
        @DisplayName("문의 저장 후 INQUIRY_CREATED_SLACK 이벤트를 outbox에 적재한다(Slack 발송 자체는 소비측이 처리)")
        void create_publishesInquiryCreatedSlackEvent() {
            Member writer = buildMember(1L, "크리에이터", "creator@test.com");
            InquiryCreateRequest request = buildRequest("환불 문의", "내용", InquiryType.GENERAL, null);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.save(any())).thenAnswer(inv -> {
                Inquiry i = inv.getArgument(0);
                ReflectionTestUtils.setField(i, "id", 10L);
                return i;
            });

            inquiryService.create(request);

            verify(outboxEventPublisher).publish(eq(OutboxEventType.INQUIRY_CREATED_SLACK), any(InquiryCreatedSlackEvent.class));
        }

        @Test
        @DisplayName("이벤트에 inquiryId/inquiryType이 담긴다")
        void create_eventCarriesInquiryIdAndType() {
            Member writer = buildMember(1L, "크리에이터", "creator@test.com");
            InquiryCreateRequest request = buildRequest("제목", "내용", InquiryType.PERFORMANCE_CHECK, 42L);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.save(any())).thenAnswer(inv -> {
                Inquiry i = inv.getArgument(0);
                ReflectionTestUtils.setField(i, "id", 10L);
                return i;
            });
            ArgumentCaptor<InquiryCreatedSlackEvent> captor = ArgumentCaptor.forClass(InquiryCreatedSlackEvent.class);

            inquiryService.create(request);

            verify(outboxEventPublisher).publish(eq(OutboxEventType.INQUIRY_CREATED_SLACK), captor.capture());
            assertThat(captor.getValue().inquiryId()).isEqualTo(10L);
            assertThat(captor.getValue().inquiryType()).isEqualTo(InquiryType.PERFORMANCE_CHECK);
        }

        @Test
        @DisplayName("refId가 있으면 이벤트에 그대로 담긴다")
        void create_eventCarriesRefId_whenPresent() {
            Member writer = buildMember(1L, "크리에이터", "creator@test.com");
            InquiryCreateRequest request = buildRequest("제목", "내용", InquiryType.PERFORMANCE_CHECK, 99L);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.save(any())).thenAnswer(inv -> {
                Inquiry i = inv.getArgument(0);
                ReflectionTestUtils.setField(i, "id", 10L);
                return i;
            });
            ArgumentCaptor<InquiryCreatedSlackEvent> captor = ArgumentCaptor.forClass(InquiryCreatedSlackEvent.class);

            inquiryService.create(request);

            verify(outboxEventPublisher).publish(eq(OutboxEventType.INQUIRY_CREATED_SLACK), captor.capture());
            assertThat(captor.getValue().inquiryRefId()).isEqualTo(99L);
        }

        @Test
        @DisplayName("refId가 없으면 이벤트의 inquiryRefId는 null이다")
        void create_eventRefIdNull_whenAbsent() {
            Member writer = buildMember(1L, "크리에이터", "creator@test.com");
            InquiryCreateRequest request = buildRequest("제목", "내용", InquiryType.GENERAL, null);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.save(any())).thenAnswer(inv -> {
                Inquiry i = inv.getArgument(0);
                ReflectionTestUtils.setField(i, "id", 10L);
                return i;
            });
            ArgumentCaptor<InquiryCreatedSlackEvent> captor = ArgumentCaptor.forClass(InquiryCreatedSlackEvent.class);

            inquiryService.create(request);

            verify(outboxEventPublisher).publish(eq(OutboxEventType.INQUIRY_CREATED_SLACK), captor.capture());
            assertThat(captor.getValue().inquiryRefId()).isNull();
        }

        @Test
        @DisplayName("이벤트에 작성자 닉네임과 이메일이 담긴다")
        void create_eventCarriesWriterInfo() {
            Member writer = buildMember(1L, "홍길동", "hong@test.com");
            InquiryCreateRequest request = buildRequest("제목", "내용", InquiryType.GENERAL, null);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.save(any())).thenAnswer(inv -> {
                Inquiry i = inv.getArgument(0);
                ReflectionTestUtils.setField(i, "id", 10L);
                return i;
            });
            ArgumentCaptor<InquiryCreatedSlackEvent> captor = ArgumentCaptor.forClass(InquiryCreatedSlackEvent.class);

            inquiryService.create(request);

            verify(outboxEventPublisher).publish(eq(OutboxEventType.INQUIRY_CREATED_SLACK), captor.capture());
            assertThat(captor.getValue().writerNickName()).isEqualTo("홍길동");
            assertThat(captor.getValue().writerEmail()).isEqualTo("hong@test.com");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  createWithWriter — 작성자를 직접 받아 문의 생성
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("createWithWriter — 작성자 직접 전달로 문의 생성")
    class CreateWithWriterTests {

        @Test
        @DisplayName("전달받은 작성자·필드로 문의를 저장한다")
        void createWithWriter_savesInquiryWithGivenFields() {
            Member writer = buildMember(2L, "크리에이터", "c@test.com");
            when(inquiryPort.save(any())).thenAnswer(inv -> {
                Inquiry i = inv.getArgument(0);
                ReflectionTestUtils.setField(i, "id", 20L);
                return i;
            });

            inquiryService.createWithWriter(writer, InquiryType.MEMBER_STATUS, 2L, "가입 검증", "이메일: c@test.com");

            verify(inquiryPort).save(argThat(i ->
                    i.getWriter().equals(writer) &&
                    i.getInquiryType() == InquiryType.MEMBER_STATUS &&
                    i.getInquiryRefId().equals(2L) &&
                    "가입 검증".equals(i.getTitle()) &&
                    i.getInquiryStatus() == InquiryStatus.PENDING
            ));
        }

        @Test
        @DisplayName("securityMemberRead를 호출하지 않는다")
        void createWithWriter_doesNotCallSecurityMemberRead() {
            Member writer = buildMember(2L, "크리에이터", "c@test.com");
            when(inquiryPort.save(any())).thenAnswer(inv -> {
                Inquiry i = inv.getArgument(0);
                ReflectionTestUtils.setField(i, "id", 20L);
                return i;
            });

            inquiryService.createWithWriter(writer, InquiryType.GENERAL, null, "제목", "내용");

            verify(memberService, never()).securityMemberRead();
        }

        @Test
        @DisplayName("저장 후 INQUIRY_CREATED_SLACK 이벤트를 outbox에 적재한다")
        void createWithWriter_publishesInquiryCreatedSlackEvent() {
            Member writer = buildMember(2L, "크리에이터", "c@test.com");
            when(inquiryPort.save(any())).thenAnswer(inv -> {
                Inquiry i = inv.getArgument(0);
                ReflectionTestUtils.setField(i, "id", 20L);
                return i;
            });

            inquiryService.createWithWriter(writer, InquiryType.PERFORMANCE_CHECK, 5L, "공연 삭제 요청", "내용");

            verify(outboxEventPublisher).publish(eq(OutboxEventType.INQUIRY_CREATED_SLACK), any(InquiryCreatedSlackEvent.class));
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getAdminList — 관리자 문의 목록 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getAdminList — 관리자 문의 목록 조회")
    class GetAdminListTests {

        @Test
        @DisplayName("repository에 요청을 위임하고 결과를 그대로 반환한다")
        void getAdminList_delegatesToRepository() {
            InquiryListRequest request = new InquiryListRequest();
            InquiryListResponse expected = new InquiryListResponse(List.of(), false);
            when(inquiryPort.getList(request)).thenReturn(expected);

            InquiryListResponse result = inquiryService.getAdminList(request);

            assertThat(result).isSameAs(expected);
            verify(inquiryPort).getList(request);
        }

        @Test
        @DisplayName("repository가 hasNext=true를 반환하면 그대로 전달된다")
        void getAdminList_hasNextTrue_propagated() {
            InquiryListRequest request = new InquiryListRequest();
            when(inquiryPort.getList(request))
                    .thenReturn(new InquiryListResponse(List.of(), true));

            InquiryListResponse result = inquiryService.getAdminList(request);

            assertThat(result.getHasNext()).isTrue();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getAdminDetail / resolveRefDetail — 관리자 문의 상세 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getAdminDetail — 관리자 문의 상세 조회")
    class GetAdminDetailTests {

        @Test
        @DisplayName("존재하지 않는 ID이면 RuntimeException이 발생한다")
        void getAdminDetail_notFound_throwsRuntimeException() {
            when(inquiryPort.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> inquiryService.getAdminDetail(999L))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("존재하지 않는 문의입니다");
        }

        @Test
        @DisplayName("GENERAL 타입이면 refDetail이 null이다")
        void getAdminDetail_generalType_refDetailIsNull() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.GENERAL, InquiryStatus.PENDING, null);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            InquiryDetailResponse result = inquiryService.getAdminDetail(1L);

            assertThat(result.getRefDetail()).isNull();
        }

        @Test
        @DisplayName("refId가 null이면 타입과 무관하게 refDetail이 null이다")
        void getAdminDetail_nullRefId_refDetailIsNull() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, null);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            InquiryDetailResponse result = inquiryService.getAdminDetail(1L);

            assertThat(result.getRefDetail()).isNull();
            verify(memberPort, never()).findById(any());
        }

        @Test
        @DisplayName("MEMBER_STATUS + refId → 회원 정보(AdminMemberResponse)를 refDetail로 반환한다")
        void getAdminDetail_memberStatus_returnsAdminMemberResponse() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Member refMember = buildMember(5L, "연관회원", "ref@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, 5L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(memberPort.findById(5L)).thenReturn(Optional.of(refMember));

            InquiryDetailResponse result = inquiryService.getAdminDetail(1L);

            assertThat(result.getRefDetail()).isInstanceOf(com.yeogong.demo.admin.dto.AdminMemberResponse.class);
            com.yeogong.demo.admin.dto.AdminMemberResponse memberResp =
                    (com.yeogong.demo.admin.dto.AdminMemberResponse) result.getRefDetail();
            assertThat(memberResp.getId()).isEqualTo(5L);
            assertThat(memberResp.getNickName()).isEqualTo("연관회원");
        }

        @Test
        @DisplayName("MEMBER_STATUS + 존재하지 않는 refId → RuntimeException이 발생한다")
        void getAdminDetail_memberStatus_refMemberNotFound_throwsRuntimeException() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, 999L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(memberPort.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> inquiryService.getAdminDetail(1L))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("연관 회원을 찾을 수 없습니다");
        }

        @Test
        @DisplayName("PERFORMANCE_CHECK + 일반 공연(kopisId null) → ticketAccountService 호출 후 AdminPerformanceDetailResponse 반환")
        void getAdminDetail_performanceCheck_nonKopis_returnsAdminPerformanceDetailResponse() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.PERFORMANCE_CHECK, InquiryStatus.PENDING, 10L);
            Performance performance = stubNonKopisPerformance(10L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(performancePort.findPerformanceById(10L)).thenReturn(performance);
            when(ticketAccountService.getTicketAccountByPerformanceId(10L))
                    .thenReturn(TicketAccountResponse.of(10L));
            when(ticketAccountService.getTicketDatesByPerformanceId(10L)).thenReturn(List.of());

            InquiryDetailResponse result = inquiryService.getAdminDetail(1L);

            assertThat(result.getRefDetail())
                    .isInstanceOf(com.yeogong.demo.admin.dto.AdminPerformanceDetailResponse.class);
            verify(performancePort).findPerformanceById(10L);
            verify(ticketAccountService).getTicketAccountByPerformanceId(10L);
            verify(ticketAccountService).getTicketDatesByPerformanceId(10L);
        }

        @Test
        @DisplayName("PERFORMANCE_CHECK + KOPIS 공연(kopisId 존재) → ticketAccountService 호출 없이 AdminPerformanceDetailResponse 반환")
        void getAdminDetail_performanceCheck_kopisPerformance_skipTicketService() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.PERFORMANCE_CHECK, InquiryStatus.PENDING, 10L);
            Performance performance = stubKopisPerformance(10L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(performancePort.findPerformanceById(10L)).thenReturn(performance);

            InquiryDetailResponse result = inquiryService.getAdminDetail(1L);

            assertThat(result.getRefDetail())
                    .isInstanceOf(com.yeogong.demo.admin.dto.AdminPerformanceDetailResponse.class);
            verify(ticketAccountService, never()).getTicketAccountByPerformanceId(any());
            verify(ticketAccountService, never()).getTicketDatesByPerformanceId(any());
        }

        @Test
        @DisplayName("PERFORMANCE_DUPLICATE + 일반 공연 → PERFORMANCE_CHECK와 동일하게 ticketAccountService 호출")
        void getAdminDetail_performanceDuplicate_nonKopis_callsTicketService() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.PERFORMANCE_DUPLICATE, InquiryStatus.PENDING, 20L);
            Performance performance = stubNonKopisPerformance(20L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(performancePort.findPerformanceById(20L)).thenReturn(performance);
            when(ticketAccountService.getTicketAccountByPerformanceId(20L))
                    .thenReturn(TicketAccountResponse.of(20L));
            when(ticketAccountService.getTicketDatesByPerformanceId(20L)).thenReturn(List.of());

            InquiryDetailResponse result = inquiryService.getAdminDetail(1L);

            assertThat(result.getRefDetail())
                    .isInstanceOf(com.yeogong.demo.admin.dto.AdminPerformanceDetailResponse.class);
            verify(ticketAccountService).getTicketAccountByPerformanceId(20L);
            verify(ticketAccountService).getTicketDatesByPerformanceId(20L);
        }

        @Test
        @DisplayName("PERFORMANCE_DUPLICATE + KOPIS 공연 → ticketAccountService 호출 없음")
        void getAdminDetail_performanceDuplicate_kopisPerformance_skipTicketService() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.PERFORMANCE_DUPLICATE, InquiryStatus.PENDING, 20L);
            Performance performance = stubKopisPerformance(20L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(performancePort.findPerformanceById(20L)).thenReturn(performance);

            inquiryService.getAdminDetail(1L);

            verify(ticketAccountService, never()).getTicketAccountByPerformanceId(any());
            verify(ticketAccountService, never()).getTicketDatesByPerformanceId(any());
        }

        @Test
        @DisplayName("PERFORMANCE_CHECK → 공연 상세의 총 좌석 수(amount)는 활성 시즌 좌석 수로 채운다")
        void getAdminDetail_performanceCheck_amountFromCurrentSeason() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.PERFORMANCE_CHECK, InquiryStatus.PENDING, 10L);
            Performance performance = stubNonKopisPerformance(10L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(performancePort.findPerformanceById(10L)).thenReturn(performance);
            when(ticketAccountService.getTicketAccountByPerformanceId(10L))
                    .thenReturn(TicketAccountResponse.of(10L));
            when(ticketAccountService.getTicketDatesByPerformanceId(10L)).thenReturn(List.of());
            when(ticketAccountService.findCurrentSeasonAmount(performance)).thenReturn(120L);

            InquiryDetailResponse result = inquiryService.getAdminDetail(1L);

            assertThat(((com.yeogong.demo.admin.dto.AdminPerformanceDetailResponse) result.getRefDetail()).getAmount())
                    .isEqualTo(120L);
        }

        @Test
        @DisplayName("응답에 문의 기본 정보(제목·타입·상태·작성자)가 포함된다")
        void getAdminDetail_responseContainsInquiryFields() {
            Member writer = buildMember(1L, "홍길동", "hong@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.GENERAL, InquiryStatus.REJECTED, null);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            InquiryDetailResponse result = inquiryService.getAdminDetail(1L);

            assertThat(result.getId()).isEqualTo(1L);
            assertThat(result.getWriterNickName()).isEqualTo("홍길동");
            assertThat(result.getWriterEmail()).isEqualTo("hong@test.com");
            assertThat(result.getInquiryType()).isEqualTo(InquiryType.GENERAL);
            assertThat(result.getInquiryStatus()).isEqualTo(InquiryStatus.REJECTED);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  updateInquiry — 관리자 문의 상태 변경 / 처리
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("updateInquiry — 관리자 문의 처리 (COMPLETE / REJECT)")
    class UpdateInquiryTests {

        @Test
        @DisplayName("문의 상태 전이를 먼저 검증·반영한 뒤 유형별 부수효과를 수행한다")
        void updateInquiry_appliesInquiryTransitionBeforeSideEffect() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.GENERAL, InquiryStatus.PENDING, null);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.COMPLETE, null));

            verify(inquiryStatusTransitionService).transition(inquiry, InquiryEvent.COMPLETE);
        }

        @Test
        @DisplayName("이미 종료된(COMPLETED/REJECTED) 문의를 다시 처리하려 하면 예외가 전파되고 부수효과가 실행되지 않는다")
        void updateInquiry_alreadyTerminal_propagatesExceptionWithoutSideEffect() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.COMPLETED, 5L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            doThrow(new InvalidInquiryStatusTransitionException("허용되지 않는 전이"))
                    .when(inquiryStatusTransitionService).transition(inquiry, InquiryEvent.REJECT);

            assertThatThrownBy(() ->
                    inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null)))
                    .isInstanceOf(InvalidInquiryStatusTransitionException.class);

            verify(memberPort, never()).findById(any());
            verify(memberPort, never()).delete(any());
            verify(performanceUpdateService, never()).deletePerformance(any());
        }

        @Test
        @DisplayName("GENERAL + COMPLETE → 추가 처리 없다")
        void updateInquiry_generalComplete_noSideEffect() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.GENERAL, InquiryStatus.PENDING, null);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.COMPLETE, null));

            verify(memberPort, never()).findById(any());
            verify(performanceUpdateService, never()).deletePerformance(any());
        }

        @Test
        @DisplayName("GENERAL + REJECT → 추가 처리 없다")
        void updateInquiry_generalReject_noSideEffect() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.GENERAL, InquiryStatus.PENDING, null);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null));

            verify(memberPort, never()).findById(any());
            verify(performanceUpdateService, never()).deletePerformance(any());
        }

        @Test
        @DisplayName("MEMBER_STATUS + COMPLETE → MemberStatusTransitionService로 이벤트를 위임하고 Redis 캐시를 제거한다")
        void updateInquiry_memberStatusComplete_delegatesToTransitionServiceAndEvictsCache() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Member refMember = buildMember(5L, "연관회원", "ref@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, 5L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(memberPort.findById(5L)).thenReturn(Optional.of(refMember));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.COMPLETE, MemberEvent.FREEZE));

            verify(memberStatusTransitionService).transition(refMember, MemberEvent.FREEZE);
            verify(memberCacheRefresher).refreshAfterCommit(5L);
            verifyNoInteractions(redisUserInfoService);
            verify(memberPort, never()).delete(any());
        }

        @Test
        @DisplayName("MEMBER_STATUS + COMPLETE + memberEvent 미전달 → RuntimeException이 발생한다")
        void updateInquiry_memberStatusComplete_noMemberEvent_throwsRuntimeException() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, 5L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            assertThatThrownBy(() -> inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.COMPLETE, null)))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("memberEvent 값이 필요합니다");
        }

        @Test
        @DisplayName("MEMBER_STATUS + REJECT + 회원이 여전히 PENDING → 회원 row를 삭제하고 Redis 캐시를 제거하고 거절 메일 이벤트를 발행한다")
        void updateInquiry_memberStatusReject_pendingMember_deletesMember() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Member refMember = buildMember(5L, "연관회원", "ref@test.com");
            ReflectionTestUtils.setField(refMember, "memberStatus", MemberStatus.PENDING);
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, 5L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(memberPort.findById(5L)).thenReturn(Optional.of(refMember));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null, "서류 미비"));

            verify(memberPort).delete(refMember);
            verify(memberCacheRefresher).refreshAfterCommit(5L);
            verifyNoInteractions(redisUserInfoService);
            verify(memberStatusTransitionService, never()).transition(any(), any());
            ArgumentCaptor<MemberRejectedMailEvent> captor = ArgumentCaptor.forClass(MemberRejectedMailEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.MEMBER_REJECTED_MAIL), captor.capture());
            assertThat(captor.getValue().email()).isEqualTo("ref@test.com");
            assertThat(captor.getValue().nickName()).isEqualTo("연관회원");
            assertThat(captor.getValue().rejectReason()).isEqualTo("서류 미비");
            // buildMember()는 Member.builder()로 만들어 필드 기본값(true)이 그대로 적용된다.
            assertThat(captor.getValue().emailNotificationEnabled()).isTrue();
        }

        @Test
        @DisplayName("MEMBER_STATUS + REJECT + 회원이 이메일 알림 수신을 꺼둔 상태 → 삭제 전에 읽은 " +
                "emailNotificationEnabled=false가 이벤트에 그대로 실린다")
        void updateInquiry_memberStatusReject_emailNotificationDisabled_eventCarriesFalse() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Member refMember = buildMember(5L, "연관회원", "ref@test.com");
            ReflectionTestUtils.setField(refMember, "memberStatus", MemberStatus.PENDING);
            ReflectionTestUtils.setField(refMember, "emailNotificationEnabled", false);
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, 5L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(memberPort.findById(5L)).thenReturn(Optional.of(refMember));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null, "서류 미비"));

            ArgumentCaptor<MemberRejectedMailEvent> captor = ArgumentCaptor.forClass(MemberRejectedMailEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.MEMBER_REJECTED_MAIL), captor.capture());
            assertThat(captor.getValue().emailNotificationEnabled()).isFalse();
        }

        @Test
        @DisplayName("MEMBER_STATUS + REJECT + rejectReason 미전달 → RuntimeException, 삭제/메일 이벤트 모두 발생하지 않는다")
        void updateInquiry_memberStatusReject_noRejectReason_throwsRuntimeException() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, 5L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            assertThatThrownBy(() ->
                    inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null, null)))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("rejectReason 값이 필요합니다");

            verify(memberPort, never()).delete(any());
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        @Test
        @DisplayName("MEMBER_STATUS + REJECT + 회원이 더 이상 PENDING이 아님 → RuntimeException, 삭제·메일 이벤트 모두 발생하지 않는다")
        void updateInquiry_memberStatusReject_nonPendingMember_throwsAndDoesNotDelete() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Member refMember = buildMember(5L, "연관회원", "ref@test.com");
            ReflectionTestUtils.setField(refMember, "memberStatus", MemberStatus.COMPLETE);
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, 5L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(memberPort.findById(5L)).thenReturn(Optional.of(refMember));

            assertThatThrownBy(() ->
                    inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null, "서류 미비")))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("PENDING 상태가 아닌 회원");

            verify(memberPort, never()).delete(any());
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        @Test
        @DisplayName("PERFORMANCE_CHECK + COMPLETE → 공연 soft delete가 실행된다")
        void updateInquiry_performanceCheckComplete_deletesPerformance() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.PERFORMANCE_CHECK, InquiryStatus.PENDING, 10L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.COMPLETE, null));

            verify(performanceUpdateService).deletePerformance(10L);
        }

        @Test
        @DisplayName("PERFORMANCE_DUPLICATE + COMPLETE → 공연 soft delete가 실행된다")
        void updateInquiry_performanceDuplicateComplete_deletesPerformance() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.PERFORMANCE_DUPLICATE, InquiryStatus.PENDING, 20L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.COMPLETE, null));

            verify(performanceUpdateService).deletePerformance(20L);
        }

        @Test
        @DisplayName("PERFORMANCE_CHECK + REJECT → 공연은 그대로 두고 문의만 닫힌다")
        void updateInquiry_performanceCheckReject_doesNotDeletePerformance() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.PERFORMANCE_CHECK, InquiryStatus.PENDING, 10L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null));

            verify(performanceUpdateService, never()).deletePerformance(any());
        }

        @Test
        @DisplayName("PERFORMANCE_DUPLICATE + REJECT → 공연은 그대로 두고 문의만 닫힌다")
        void updateInquiry_performanceDuplicateReject_doesNotDeletePerformance() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.PERFORMANCE_DUPLICATE, InquiryStatus.PENDING, 20L);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null));

            verify(performanceUpdateService, never()).deletePerformance(any());
        }

        @Test
        @DisplayName("존재하지 않는 문의 ID이면 RuntimeException이 발생한다")
        void updateInquiry_notFound_throwsRuntimeException() {
            when(inquiryPort.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> inquiryService.updateInquiry(999L, buildUpdateRequest(InquiryEvent.COMPLETE, null)))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("존재하지 않는 문의입니다");
        }

        @Test
        @DisplayName("COMPLETE 처리 시 처리한 관리자·응답 내용·응답일자가 문의 객체에 기록된다")
        void updateInquiry_complete_recordsResponseOnInquiry() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Member admin = buildMember(99L, "관리자", "admin@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.GENERAL, InquiryStatus.PENDING, null);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(memberService.securityMemberRead()).thenReturn(admin);

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.COMPLETE, null, null, "확인했습니다."));

            assertThat(inquiry.getResponder()).isEqualTo(admin);
            assertThat(inquiry.getResponseContent()).isEqualTo("확인했습니다.");
            assertThat(inquiry.getResponseDate()).isNotNull();
        }

        @Test
        @DisplayName("REJECT 처리 시에도 응답자·응답 내용·응답일자가 기록된다")
        void updateInquiry_reject_recordsResponseOnInquiry() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Member admin = buildMember(99L, "관리자", "admin@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.GENERAL, InquiryStatus.PENDING, null);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            when(memberService.securityMemberRead()).thenReturn(admin);

            inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null, null, "반려합니다."));

            assertThat(inquiry.getResponder()).isEqualTo(admin);
            assertThat(inquiry.getResponseContent()).isEqualTo("반려합니다.");
            assertThat(inquiry.getResponseDate()).isNotNull();
        }

        @Test
        @DisplayName("이미 종료된 문의를 재처리하려 하면 응답도 기록되지 않는다")
        void updateInquiry_alreadyTerminal_doesNotRecordResponse() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(1L, writer, InquiryType.GENERAL, InquiryStatus.COMPLETED, null);
            when(inquiryPort.findById(1L)).thenReturn(Optional.of(inquiry));
            doThrow(new InvalidInquiryStatusTransitionException("허용되지 않는 전이"))
                    .when(inquiryStatusTransitionService).transition(inquiry, InquiryEvent.REJECT);

            assertThatThrownBy(() ->
                    inquiryService.updateInquiry(1L, buildUpdateRequest(InquiryEvent.REJECT, null)))
                    .isInstanceOf(InvalidInquiryStatusTransitionException.class);

            assertThat(inquiry.getResponder()).isNull();
            assertThat(inquiry.getResponseContent()).isNull();
            assertThat(inquiry.getResponseDate()).isNull();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getMyList — 작성자 본인 문의 목록
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getMyList — 작성자 본인 문의 목록 조회")
    class GetMyListTests {

        @Test
        @DisplayName("securityMemberRead로 읽은 회원 ID를 필터로 repository에 위임한다")
        void getMyList_delegatesWithWriterId() {
            Member writer = buildMember(7L, "작성자", "w@test.com");
            InquiryListRequest request = new InquiryListRequest();
            InquiryListResponse expected = new InquiryListResponse(List.of(), false);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.getListByWriter(request, 7L)).thenReturn(expected);

            InquiryListResponse result = inquiryService.getMyList(request);

            assertThat(result).isSameAs(expected);
            verify(inquiryPort).getListByWriter(request, 7L);
        }

        @Test
        @DisplayName("다른 회원 ID로는 repository를 호출하지 않는다")
        void getMyList_doesNotCallRepositoryWithDifferentId() {
            Member writer = buildMember(7L, "작성자", "w@test.com");
            InquiryListRequest request = new InquiryListRequest();
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.getListByWriter(any(), any())).thenReturn(new InquiryListResponse(List.of(), false));

            inquiryService.getMyList(request);

            verify(inquiryPort, never()).getListByWriter(any(), eq(99L));
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getMyDetail — 작성자 본인 문의 상세 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getMyDetail — 작성자 본인 문의 상세 조회")
    class GetMyDetailTests {

        @Test
        @DisplayName("본인이 작성한 문의이면 상세 정보를 반환한다")
        void getMyDetail_ownInquiry_returnsDetail() {
            Member writer = buildMember(1L, "홍길동", "hong@test.com");
            Inquiry inquiry = buildInquiry(10L, writer, InquiryType.GENERAL, InquiryStatus.PENDING, null);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.findById(10L)).thenReturn(Optional.of(inquiry));

            InquiryDetailResponse result = inquiryService.getMyDetail(10L);

            assertThat(result.getId()).isEqualTo(10L);
            assertThat(result.getWriterNickName()).isEqualTo("홍길동");
        }

        @Test
        @DisplayName("타인의 문의이면 RuntimeException이 발생한다")
        void getMyDetail_othersInquiry_throwsRuntimeException() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Member other = buildMember(2L, "타인", "other@test.com");
            Inquiry inquiry = buildInquiry(10L, other, InquiryType.GENERAL, InquiryStatus.PENDING, null);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.findById(10L)).thenReturn(Optional.of(inquiry));

            assertThatThrownBy(() -> inquiryService.getMyDetail(10L))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("본인이 작성한 문의만 조회");
        }

        @Test
        @DisplayName("존재하지 않는 문의 ID이면 RuntimeException이 발생한다")
        void getMyDetail_notFound_throwsRuntimeException() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> inquiryService.getMyDetail(999L))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("존재하지 않는 문의입니다");
        }

        @Test
        @DisplayName("getMyDetail 응답에는 refDetail이 포함되지 않는다 (null)")
        void getMyDetail_refDetailIsAlwaysNull() {
            Member writer = buildMember(1L, "작성자", "w@test.com");
            Inquiry inquiry = buildInquiry(10L, writer, InquiryType.MEMBER_STATUS, InquiryStatus.PENDING, 5L);
            when(memberService.securityMemberRead()).thenReturn(writer);
            when(inquiryPort.findById(10L)).thenReturn(Optional.of(inquiry));

            InquiryDetailResponse result = inquiryService.getMyDetail(10L);

            assertThat(result.getRefDetail()).isNull();
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private Member buildMember(Long id, String nickName, String email) {
        Member member = Member.builder()
                .email(email)
                .nickName(nickName)
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .loginType(LoginType.LOCAL)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(member, "id", id);
        return member;
    }

    private Inquiry buildInquiry(Long id, Member writer, InquiryType type, InquiryStatus status, Long refId) {
        Inquiry inquiry = new Inquiry(writer, "테스트 문의 제목", "테스트 문의 내용", type, refId);
        ReflectionTestUtils.setField(inquiry, "id", id);
        if (status != InquiryStatus.PENDING) {
            inquiry.updateStatus(status);
        }
        return inquiry;
    }

    private InquiryCreateRequest buildRequest(String title, String description, InquiryType type, Long refId) {
        InquiryCreateRequest request = new InquiryCreateRequest();
        ReflectionTestUtils.setField(request, "title", title);
        ReflectionTestUtils.setField(request, "description", description);
        ReflectionTestUtils.setField(request, "inquiryType", type);
        ReflectionTestUtils.setField(request, "inquiryRefId", refId);
        return request;
    }

    private InquiryUpdateRequest buildUpdateRequest(InquiryEvent event, MemberEvent memberEvent) {
        return buildUpdateRequest(event, memberEvent, null);
    }

    private InquiryUpdateRequest buildUpdateRequest(InquiryEvent event, MemberEvent memberEvent, String rejectReason) {
        return buildUpdateRequest(event, memberEvent, rejectReason, "관리자 응답 내용");
    }

    private InquiryUpdateRequest buildUpdateRequest(
            InquiryEvent event, MemberEvent memberEvent, String rejectReason, String responseContent) {
        InquiryUpdateRequest request = new InquiryUpdateRequest();
        ReflectionTestUtils.setField(request, "event", event);
        ReflectionTestUtils.setField(request, "memberEvent", memberEvent);
        ReflectionTestUtils.setField(request, "rejectReason", rejectReason);
        ReflectionTestUtils.setField(request, "responseContent", responseContent);
        return request;
    }

    /** kopisId가 null인 일반 자체 공연 */
    private Performance stubNonKopisPerformance(Long id) {
        Performance performance = mock(Performance.class);
        when(performance.getId()).thenReturn(id);
        when(performance.isKopisLinked()).thenReturn(false);
        when(performance.getCrewInfos()).thenReturn(List.of());
        when(performance.getGenreAssociations()).thenReturn(List.of());
        when(performance.getMember()).thenReturn(null);
        return performance;
    }

    /** kopisId가 존재하는 KOPIS 연동 공연 */
    private Performance stubKopisPerformance(Long id) {
        Performance performance = mock(Performance.class);
        when(performance.getId()).thenReturn(id);
        when(performance.isKopisLinked()).thenReturn(true);
        when(performance.getCrewInfos()).thenReturn(List.of());
        when(performance.getGenreAssociations()).thenReturn(List.of());
        when(performance.getMember()).thenReturn(null);
        return performance;
    }
}

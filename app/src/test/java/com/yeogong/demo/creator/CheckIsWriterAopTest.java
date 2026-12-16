package com.yeogong.demo.creator;

import java.util.concurrent.atomic.AtomicBoolean;
import java.io.ByteArrayOutputStream;
import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.creator.dto.ReservationSummaryDto;
import com.yeogong.demo.creator.service.CreatorService;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performancenotice.repository.PerformanceNoticeRepository;
import com.yeogong.demo.performance.service.PerformanceRegisterService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.settlement.dto.SettlementItemDto;
import com.yeogong.demo.ticket.dto.TicketAccountResponse;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.service.TicketAccountService;
import com.yeogong.demo.inquiry.InquiryService;
import com.yeogong.demo.util.aop.CheckIsWriterAop;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * 경량 Spring 컨텍스트(DB/Redis 없음)에서 @IsWriter AOP 동작 여부만 검증한다.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = CheckIsWriterAopTest.TestConfig.class)
class CheckIsWriterAopTest {

    @Configuration
    @EnableAspectJAutoProxy
    static class TestConfig {

        @Bean MemberService memberService() { return mock(MemberService.class); }
        @Bean PerformancePort performancePort() { return mock(PerformancePort.class); }
        @Bean PerformanceRegisterService performanceRegisterService() { return mock(PerformanceRegisterService.class); }
        @Bean PerformanceUpdateService performanceUpdateService() { return mock(PerformanceUpdateService.class); }
        @Bean TicketAccountService ticketAccountService() { return mock(TicketAccountService.class); }
        @Bean TicketDatePort ticketDatePort() { return mock(TicketDatePort.class); }
        @Bean OrderPort orderPort() { return mock(OrderPort.class); }
        @Bean InquiryService inquiryService() { return mock(InquiryService.class); }
        @Bean SettlementPort settlementAdvanceRepository() { return mock(SettlementPort.class); }

        @Bean
        CheckIsWriterAop checkIsWriterAop(MemberService memberService,
                                          PerformancePort performancePort) {
            return new CheckIsWriterAop(memberService, performancePort, mock(com.yeogong.demo.performancenotice.port.PerformanceNoticePort.class));
        }

        @Bean
        CreatorService creatorService(PerformanceRegisterService performanceRegisterService,
                                      PerformanceUpdateService performanceUpdateService,
                                      MemberService memberService,
                                      PerformancePort performancePort,
                                      TicketAccountService ticketAccountService,
                                      TicketDatePort ticketDatePort,
                                      OrderPort orderPort,
                                      InquiryService inquiryService,
                                      SettlementPort settlementAdvanceRepository) {
            return new CreatorService(performanceRegisterService, performanceUpdateService,
                    performancePort, memberService, ticketAccountService, ticketDatePort,
                    orderPort, inquiryService, settlementAdvanceRepository);
        }
    }

    @Autowired private CreatorService creatorService;
    @Autowired private MemberService memberService;
    @Autowired private PerformancePort performancePort;
    @Autowired private TicketAccountService ticketAccountService;
    @Autowired private TicketDatePort ticketDatePort;
    @Autowired private OrderPort orderPort;
    @Autowired private InquiryService inquiryService;
    @Autowired private SettlementPort settlementAdvanceRepository;

    private static final Long PERFORMANCE_ID  = 1L;
    private static final Long TICKET_DATE_ID  = 5L;
    private static final Long WRITER_ID       = 10L;
    private static final Long OTHER_ID        = 99L;

    @BeforeEach
    void resetMocks() {
        reset(memberService, performancePort,
                ticketAccountService, ticketDatePort, orderPort, inquiryService,
                settlementAdvanceRepository);
    }

    // ── 헬퍼 ─────────────────────────────────────────────────────────────

    private Member stubMember(Long id) {
        Member m = new Member();
        ReflectionTestUtils.setField(m, "id", id);
        return m;
    }

    private Performance stubPerformance(Member writer) {
        Performance p = new Performance();
        ReflectionTestUtils.setField(p, "member", writer);
        ReflectionTestUtils.setField(p, "title", "테스트 공연");
        return p;
    }

    /** AOP가 사용하는 findMemberIdByPerformanceId 스텁 (공연이 존재하고 ownerId가 있는 경우) */
    private void stubAopOwner(Long ownerId) {
        when(performancePort.findMemberIdByPerformanceId(PERFORMANCE_ID))
                .thenReturn(Optional.of(ownerId));
    }

    /** update / delete 통과 시 내부 fetchDetail() 호출에 필요한 최소 스텁 */
    private void stubFetchDetail(Performance performance) {
        when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(performance);
        when(ticketAccountService.getTicketAccount(performance, null))
                .thenReturn(TicketAccountResponse.builder().build());
        when(ticketAccountService.getTicketDatesByPerformanceId(PERFORMANCE_ID, null, null)).thenReturn(List.of());
    }

    // ── update ────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("update — @IsWriter AOP")
    class Update {

        @Test
        @DisplayName("작성자 본인이면 AOP를 통과하여 메서드가 실행된다")
        void writer_proceeds() {
            Member writer = stubMember(WRITER_ID);
            Performance perf = stubPerformance(writer);
            when(memberService.securityMemberRead()).thenReturn(writer);
            stubAopOwner(WRITER_ID);
            stubFetchDetail(perf);

            assertThatNoException().isThrownBy(() -> creatorService.update(PERFORMANCE_ID, null));
        }

        @Test
        @DisplayName("작성자가 아닌 사용자는 RuntimeException이 발생한다")
        void nonWriter_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(OTHER_ID));
            stubAopOwner(WRITER_ID);

            assertThatThrownBy(() -> creatorService.update(PERFORMANCE_ID, null))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("수정·삭제 권한이 없습니다");
        }

        @Test
        @DisplayName("존재하지 않는 공연 ID이면 RuntimeException이 발생한다")
        void performanceNotFound_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(WRITER_ID));
            when(performancePort.findMemberIdByPerformanceId(PERFORMANCE_ID))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> creatorService.update(PERFORMANCE_ID, null))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("없는 공연입니다");
        }
    }

    // ── deletePerformanceInfos ────────────────────────────────────────────

    @Nested
    @DisplayName("deletePerformanceInfos — @IsWriter AOP")
    class DeletePerformanceInfos {

        @Test
        @DisplayName("작성자 본인이면 AOP를 통과하여 메서드가 실행된다")
        void writer_proceeds() {
            Member writer = stubMember(WRITER_ID);
            Performance perf = stubPerformance(writer);
            when(memberService.securityMemberRead()).thenReturn(writer);
            stubAopOwner(WRITER_ID);
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(perf);

            assertThatNoException().isThrownBy(() -> creatorService.deletePerformanceInfos(PERFORMANCE_ID));
        }

        @Test
        @DisplayName("작성자가 아닌 사용자는 RuntimeException이 발생한다")
        void nonWriter_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(OTHER_ID));
            stubAopOwner(WRITER_ID);

            assertThatThrownBy(() -> creatorService.deletePerformanceInfos(PERFORMANCE_ID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("수정·삭제 권한이 없습니다");
        }

        @Test
        @DisplayName("존재하지 않는 공연 ID이면 RuntimeException이 발생한다")
        void performanceNotFound_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(WRITER_ID));
            when(performancePort.findMemberIdByPerformanceId(PERFORMANCE_ID))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> creatorService.deletePerformanceInfos(PERFORMANCE_ID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("없는 공연입니다");
        }
    }

    // ── getReservationSummary ─────────────────────────────────────────────

    @Nested
    @DisplayName("getReservationSummary — @IsWriter AOP")
    class GetReservationSummary {

        @Test
        @DisplayName("작성자 본인이면 AOP를 통과하고 ReservationSummaryDto가 반환된다")
        void writer_proceeds_andReturnsSummary() {
            Member writer = stubMember(WRITER_ID);
            Performance perf = stubPerformance(writer);
            when(memberService.securityMemberRead()).thenReturn(writer);
            stubAopOwner(WRITER_ID);
            when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(perf);
            when(orderPort.getOrderAggsForSummary(PERFORMANCE_ID, TICKET_DATE_ID))
                    .thenReturn(List.of());

            ReservationSummaryDto result = creatorService.getReservationSummary(PERFORMANCE_ID, TICKET_DATE_ID);

            assertThat(result).isNotNull();
            assertThat(result.getPerformanceTitle()).isEqualTo("테스트 공연");
            assertThat(result.getSession()).isNull();
        }

        @Test
        @DisplayName("작성자가 아닌 사용자는 RuntimeException이 발생한다")
        void nonWriter_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(OTHER_ID));
            stubAopOwner(WRITER_ID);

            assertThatThrownBy(() -> creatorService.getReservationSummary(PERFORMANCE_ID, TICKET_DATE_ID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("수정·삭제 권한이 없습니다");
        }

        @Test
        @DisplayName("존재하지 않는 공연 ID이면 RuntimeException이 발생한다")
        void performanceNotFound_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(WRITER_ID));
            when(performancePort.findMemberIdByPerformanceId(PERFORMANCE_ID))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> creatorService.getReservationSummary(PERFORMANCE_ID, TICKET_DATE_ID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("없는 공연입니다");
        }
    }

    // ── getSettlements ────────────────────────────────────────────────────

    @Nested
    @DisplayName("getSettlements — @IsWriter AOP")
    class GetSettlements {

        @Test
        @DisplayName("작성자 본인이면 AOP를 통과하고 정산 내역이 반환된다")
        void writer_proceeds_andReturnsSettlements() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(WRITER_ID));
            stubAopOwner(WRITER_ID);
            LocalDateTime enableDate = LocalDateTime.of(2026, 8, 1, 19, 0);
            TicketDate ticketDate = TicketDate.builder().enableDate(enableDate).build();
            when(ticketDatePort.findByIdAndPerformanceId(TICKET_DATE_ID, PERFORMANCE_ID))
                    .thenReturn(Optional.of(ticketDate));
            SettlementItemDto response = mock(SettlementItemDto.class);
            when(settlementAdvanceRepository.getSettlementForRound(PERFORMANCE_ID, TICKET_DATE_ID))
                    .thenReturn(response);

            SettlementItemDto result = creatorService.getSettlements(PERFORMANCE_ID, TICKET_DATE_ID);

            assertThat(result).isSameAs(response);
        }

        @Test
        @DisplayName("작성자가 아닌 사용자는 RuntimeException이 발생한다")
        void nonWriter_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(OTHER_ID));
            stubAopOwner(WRITER_ID);

            assertThatThrownBy(() -> creatorService.getSettlements(PERFORMANCE_ID, TICKET_DATE_ID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("수정·삭제 권한이 없습니다");
        }

        @Test
        @DisplayName("존재하지 않는 공연 ID이면 RuntimeException이 발생한다")
        void performanceNotFound_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(WRITER_ID));
            when(performancePort.findMemberIdByPerformanceId(PERFORMANCE_ID))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> creatorService.getSettlements(PERFORMANCE_ID, TICKET_DATE_ID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("없는 공연입니다");
        }
    }

    // ── exportReservationsCsv ─────────────────────────────────────────────

    @Nested
    @DisplayName("exportReservationsCsv — @IsWriter AOP")
    class ExportReservationsCsv {

        @Test
        @DisplayName("작성자 본인이면 AOP를 통과하고 CSV가 출력 스트림에 쓰인다")
        void writer_proceeds_andWritesCsv() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(WRITER_ID));
            stubAopOwner(WRITER_ID);
            ByteArrayOutputStream out = new ByteArrayOutputStream();

            creatorService.exportReservationsCsv(PERFORMANCE_ID, TICKET_DATE_ID, () -> out);

            assertThat(out.toByteArray()).isNotEmpty(); // 최소한 BOM + 헤더
        }

        @Test
        @DisplayName("작성자가 아닌 사용자는 RuntimeException이 발생한다")
        void nonWriter_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(OTHER_ID));
            stubAopOwner(WRITER_ID);

            AtomicBoolean opened = new AtomicBoolean();

            assertThatThrownBy(() -> creatorService.exportReservationsCsv(PERFORMANCE_ID, TICKET_DATE_ID,
                    () -> { opened.set(true); return new ByteArrayOutputStream(); }))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("수정·삭제 권한이 없습니다");
            // 권한 오류 응답에 파일 다운로드 헤더가 붙지 않도록, 검증 실패 시 출력 스트림(=응답 헤더)을 열지 않는다
            assertThat(opened).isFalse();
        }

        @Test
        @DisplayName("존재하지 않는 공연 ID이면 RuntimeException이 발생한다")
        void performanceNotFound_throwsRuntimeException() {
            when(memberService.securityMemberRead()).thenReturn(stubMember(WRITER_ID));
            when(performancePort.findMemberIdByPerformanceId(PERFORMANCE_ID))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> creatorService.exportReservationsCsv(PERFORMANCE_ID, TICKET_DATE_ID,
                    ByteArrayOutputStream::new))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("없는 공연입니다");
        }
    }
}

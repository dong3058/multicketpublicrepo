package com.yeogong.demo.creator;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.creator.dto.CreatorPerformanceDetailResponse;
import com.yeogong.demo.creator.service.CreatorService;
import com.yeogong.demo.exception.BusinessAuthRequiredException;
import com.yeogong.demo.inquiry.InquiryService;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.request.PerformanceRegisterRequest;
import com.yeogong.demo.performance.service.PerformanceRegisterService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.ticket.dto.TicketAccountResponse;
import com.yeogong.demo.ticket.service.TicketAccountService;
import com.yeogong.demo.util.aop.RequireBusinessAuthAop;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * 경량 Spring 컨텍스트(DB/Redis 없음)에서 @RequireBusinessAuth AOP 동작 여부만 검증한다.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = RequireBusinessAuthAopTest.TestConfig.class)
class RequireBusinessAuthAopTest {

    @Configuration
    @EnableAspectJAutoProxy
    static class TestConfig {

        @Bean MemberService memberService() { return mock(MemberService.class); }
        @Bean PerformanceRegisterService performanceRegisterService() { return mock(PerformanceRegisterService.class); }
        @Bean PerformanceUpdateService performanceUpdateService() { return mock(PerformanceUpdateService.class); }
        @Bean PerformancePort performancePort() { return mock(PerformancePort.class); }
        @Bean TicketAccountService ticketAccountService() { return mock(TicketAccountService.class); }
        @Bean TicketDatePort ticketDatePort() { return mock(TicketDatePort.class); }
        @Bean OrderPort orderPort() { return mock(OrderPort.class); }
        @Bean InquiryService inquiryService() { return mock(InquiryService.class); }
        @Bean SettlementPort settlementAdvanceRepository() { return mock(SettlementPort.class); }

        @Bean
        RequireBusinessAuthAop requireBusinessAuthAop(MemberService memberService) {
            return new RequireBusinessAuthAop(memberService);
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
    @Autowired private PerformanceRegisterService performanceRegisterService;
    @Autowired private PerformancePort performancePort;
    @Autowired private TicketAccountService ticketAccountService;
    @Autowired private TicketDatePort ticketDatePort;

    private static final Long MEMBER_ID = 10L;
    private static final Long PERFORMANCE_ID = 1L;

    @BeforeEach
    void resetMocks() {
        reset(memberService, performanceRegisterService, performancePort,
                ticketAccountService, ticketDatePort);
    }

    private Member stubMember(boolean businessAuthCompleted) {
        Member m = new Member();
        ReflectionTestUtils.setField(m, "id", MEMBER_ID);
        ReflectionTestUtils.setField(m, "businessAuthCompleted", businessAuthCompleted);
        return m;
    }

    @Test
    @DisplayName("계좌 인증이 완료된 creator는 AOP를 통과하여 공연이 등록된다")
    void businessAuthCompleted_proceeds() {
        Member member = stubMember(true);
        when(memberService.securityMemberRead()).thenReturn(member);
        when(performanceRegisterService.register(any(), eq(member))).thenReturn(PERFORMANCE_ID);

        Performance perf = new Performance();
        ReflectionTestUtils.setField(perf, "title", "테스트 공연");
        when(performancePort.findPerformanceById(PERFORMANCE_ID)).thenReturn(perf);
        when(ticketAccountService.getTicketAccount(perf, null))
                .thenReturn(TicketAccountResponse.builder().build());
        when(ticketAccountService.getTicketDatesByPerformanceId(PERFORMANCE_ID, null, null)).thenReturn(List.of());

        CreatorPerformanceDetailResponse result = creatorService.register(new PerformanceRegisterRequest());

        assertThat(result).isNotNull();
        verify(performanceRegisterService).register(any(), eq(member));
    }

    @Test
    @DisplayName("계좌 인증이 완료되지 않은 creator는 BusinessAuthRequiredException이 발생하고 등록 로직이 실행되지 않는다")
    void businessAuthNotCompleted_throwsBusinessAuthRequiredException() {
        when(memberService.securityMemberRead()).thenReturn(stubMember(false));

        assertThatThrownBy(() -> creatorService.register(new PerformanceRegisterRequest()))
                .isInstanceOf(BusinessAuthRequiredException.class)
                .hasMessageContaining("계좌 인증이 필요합니다");

        verifyNoInteractions(performanceRegisterService);
    }
}

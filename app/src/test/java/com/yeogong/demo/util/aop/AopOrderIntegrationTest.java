package com.yeogong.demo.util.aop;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.config.infra.TransactionConfig;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.performancenotice.port.PerformanceNoticePort;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequest;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.RefType;
import com.yeogong.demo.util.ContentType;
import com.yeogong.demo.util.annotation.DistributedLock;
import com.yeogong.demo.util.annotation.EmailVerified;
import com.yeogong.demo.util.annotation.IsWriter;
import com.yeogong.demo.util.annotation.LogUserAction;
import com.yeogong.demo.util.annotation.RateLimited;
import com.yeogong.demo.util.annotation.RequireBusinessAuth;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.aop.Advisor;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.interceptor.ExposeInvocationInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * 커스텀 애스펙트 + 트랜잭션 어드바이저를 실제 Spring AOP 프록시로 한 메서드에 전부 겹쳐 걸고, 순서 때문에
 * "Required to bind 2 arguments, but only bound 1 (JoinPointMatch was NOT bound in invocation)"이 나지 않는지와
 * {@link AopOrder}에 적힌 순서대로 실행되는지 확인한다.
 *
 * <p>Mockito 단위 테스트는 프록시를 거치지 않아 이 문제를 못 잡는다. 인프라(Redis/Redisson/DB)는 쓰지 않고
 * 애스펙트 의존성만 mock으로 둔다 — 검증 대상은 프록시 체인 구성뿐이다.</p>
 */
@SpringJUnitConfig(AopOrderIntegrationTest.TestConfig.class)
@DisplayName("AOP 실행 순서 — 실제 프록시 체인 검증")
class AopOrderIntegrationTest {

    private static final Long MEMBER_ID = 1L;
    private static final Long TARGET_ID = 10L;

    @Autowired private AllAspectsTarget target;
    @Autowired private RedisUserInfoService redisUserInfoService;
    @Autowired private ProxyManager<String> proxyManager;
    @Autowired private MemberService memberService;
    @Autowired private PerformancePort performancePort;
    @Autowired private RedissonClient redissonClient;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private MemberPort memberPort;
    @Autowired private com.yeogong.demo.userlog.port.UserLogBuffer userLogBuffer;
    @Autowired private Runnable probe;

    @BeforeEach
    void setUp() {
        reset(redisUserInfoService, proxyManager, memberService, performancePort, redissonClient,
                transactionManager, memberPort, probe, userLogBuffer);

        Member member = Member.builder().email("member@test.com").nickName("회원").build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        ReflectionTestUtils.setField(member, "businessAuthCompleted", true);

        when(redisUserInfoService.checkAndDeleteEmailVerified(anyString())).thenReturn(true);
        when(proxyManager.builder().build(anyString(), any(Supplier.class)).tryConsume(1L)).thenReturn(true);
        when(memberService.securityMemberRead()).thenReturn(member);
        when(performancePort.findMemberIdByPerformanceId(TARGET_ID)).thenReturn(Optional.of(MEMBER_ID));
        when(performancePort.findById(TARGET_ID)).thenReturn(Optional.of(Performance.builder().title("공연").build()));
        when(redissonClient.getLock(anyString())).thenReturn(mock(RLock.class));
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CustomUserDetail(member), null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("애스펙트 7개 + @Transactional을 한 메서드에 겹쳐도 인자 바인딩 예외 없이 실행된다")
    void allAspectsStacked_noBindingError() {
        assertThatCode(() -> target.run("member@test.com", TARGET_ID, purchaseRequest()))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("이메일 인증 → 요청 수 제한 → 권한 검사 → 분산락 → 트랜잭션 → 대상 메서드 → 사용자 로그 → 커밋 순서로 실행된다")
    void aspects_runInDeclaredOrder() {
        target.run("member@test.com", TARGET_ID, purchaseRequest());

        InOrder inOrder = Mockito.inOrder(redisUserInfoService, proxyManager, memberService, redissonClient,
                transactionManager, probe, userLogBuffer);
        inOrder.verify(redisUserInfoService).checkAndDeleteEmailVerified("member@test.com");
        inOrder.verify(proxyManager, Mockito.atLeastOnce()).builder();
        inOrder.verify(memberService, Mockito.atLeastOnce()).securityMemberRead();
        inOrder.verify(redissonClient).getLock(anyString());
        inOrder.verify(transactionManager).getTransaction(any());
        inOrder.verify(probe).run();
        // UserLogAop 실행 시점 = 조회 로그를 Redis 버퍼에 넣는 시점(대상 메서드 뒤). 이 테스트의 트랜잭션 매니저는
        // mock이라 트랜잭션 동기화가 열리지 않아 커밋 이후로 미루지 않고 바로 넣는다.
        inOrder.verify(userLogBuffer).append(any());
        inOrder.verify(transactionManager).commit(any());
    }

    @Test
    @DisplayName("프록시 체인의 첫 어드바이저는 ExposeInvocationInterceptor다 — 이게 밀리면 인자 바인딩이 실패한다")
    void exposeInvocationInterceptor_isFirst() {
        Advisor[] advisors = ((Advised) target).getAdvisors();

        assertThat(advisors[0].getAdvice()).isSameAs(ExposeInvocationInterceptor.INSTANCE);
        assertThat(java.util.Arrays.stream(advisors).skip(1).map(Advisor::getAdvice).toList())
                .doesNotContain(ExposeInvocationInterceptor.INSTANCE);
    }

    @Test
    @DisplayName("커스텀 애스펙트 중 HIGHEST_PRECEDENCE를 그대로 쓰는 것이 없다")
    void noAspectUsesHighestPrecedence() {
        List<Class<?>> aspects = List.of(EmailVerifiedAop.class, RateLimitAop.class, CheckIsWriterAop.class,
                RequireBusinessAuthAop.class, DistributedLockAop.class, UserLogAop.class);

        assertThat(aspects).allSatisfy(aspect -> {
            Order order = AnnotationUtils.findAnnotation(aspect, Order.class);
            assertThat(order).as(aspect.getSimpleName() + "에 @Order가 없다").isNotNull();
            assertThat(order.value()).as(aspect.getSimpleName()).isGreaterThan(Ordered.HIGHEST_PRECEDENCE);
        });
    }

    private TicketPurchaseRequest purchaseRequest() {
        TicketPurchaseRequest request = new TicketPurchaseRequest();
        ReflectionTestUtils.setField(request, "performanceId", TARGET_ID);
        return request;
    }

    /** 커스텀 애스펙트 6개와 @Transactional을 전부 건 대상. probe 호출로 실제 본문 실행 시점을 기록한다. */
    public static class AllAspectsTarget {

        private final Runnable probe;

        public AllAspectsTarget(Runnable probe) {
            this.probe = probe;
        }

        @EmailVerified(email = "#email")
        @RateLimited(key = "#id", prefix = "test:", capacity = 1, refillPeriodSeconds = 1)
        @IsWriter(provideContentType = ContentType.PERFORMANCE)
        @RequireBusinessAuth
        @DistributedLock(key = "#id", prefix = "test:")
        @LogUserAction(actionType = ActionType.PERFORMANCE_VIEW, refType = RefType.PERFORMANCE)
        @Transactional
        public String run(String email, Long id, TicketPurchaseRequest request) {
            probe.run();
            return "ok";
        }
    }

    @Configuration
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @Import({TransactionConfig.class, EmailVerifiedAop.class, RateLimitAop.class, CheckIsWriterAop.class,
            RequireBusinessAuthAop.class, DistributedLockAop.class, UserLogAop.class})
    static class TestConfig {

        @Bean Runnable probe() { return mock(Runnable.class); }
        @Bean AllAspectsTarget allAspectsTarget(Runnable probe) { return new AllAspectsTarget(probe); }
        @Bean RedisUserInfoService redisUserInfoService() { return mock(RedisUserInfoService.class); }
        @SuppressWarnings("unchecked")
        @Bean ProxyManager<String> proxyManager() { return mock(ProxyManager.class, Mockito.RETURNS_DEEP_STUBS); }
        @Bean MemberService memberService() { return mock(MemberService.class); }
        @Bean PerformancePort performancePort() { return mock(PerformancePort.class); }
        @Bean RedissonClient redissonClient() { return mock(RedissonClient.class); }
        @Bean PlatformTransactionManager transactionManager() { return mock(PlatformTransactionManager.class); }
        @Bean MemberPort memberPort() { return mock(MemberPort.class); }
        @Bean PerformanceNoticePort performanceNoticePort() { return mock(PerformanceNoticePort.class); }
        @Bean OutboxEventPublisher outboxEventPublisher() { return mock(OutboxEventPublisher.class); }
        @Bean com.yeogong.demo.userlog.port.UserLogBuffer userLogBuffer() { return mock(com.yeogong.demo.userlog.port.UserLogBuffer.class); }
    }
}

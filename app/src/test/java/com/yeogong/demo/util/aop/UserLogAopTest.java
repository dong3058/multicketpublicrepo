package com.yeogong.demo.util.aop;

import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.UserLogContext;
import com.yeogong.demo.userlog.domain.ActionType;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.userlog.domain.RefType;
import com.yeogong.demo.userlog.metadata.overseas.CountryTabClickMetaData;
import com.yeogong.demo.userlog.port.UserLogBuffer;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.util.annotation.LogUserAction;
import org.aspectj.lang.JoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserLogAopTest {

    @Mock private UserLogBuffer           userLogBuffer;
    @Mock private JoinPoint               joinPoint;

    @InjectMocks private UserLogAop userLogAop;

    // ── 어노테이션 인스턴스 획득용 더미 메서드 ──────────────────────────────────
    @LogUserAction(actionType = ActionType.PERFORMANCE_VIEW, refType = RefType.PERFORMANCE)
    private void dummyPerformanceView() {}

    @LogUserAction(actionType = ActionType.COUNTRY_TAB_CLICK, refType = RefType.PERFORMANCE)
    private void dummyCountryTabClick() {}

    private LogUserAction performanceViewAnnotation() throws NoSuchMethodException {
        return UserLogAopTest.class.getDeclaredMethod("dummyPerformanceView")
                .getAnnotation(LogUserAction.class);
    }

    private LogUserAction countryTabClickAnnotation() throws NoSuchMethodException {
        return UserLogAopTest.class.getDeclaredMethod("dummyCountryTabClick")
                .getAnnotation(LogUserAction.class);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    private UserLog capturePublishedUserLog() {
        ArgumentCaptor<UserLog> captor = ArgumentCaptor.forClass(UserLog.class);
        verify(userLogBuffer).append(captor.capture());
        return captor.getValue();
    }

    // ════════════════════════════════════════════════════════════════════
    //  memberSource = SECURITY_CONTEXT
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("memberSource = SECURITY_CONTEXT")
    class SecurityContextTests {

        @Test
        @DisplayName("인증된 회원 + UserLogContext 인자 → 올바른 필드로 outbox에 발행")
        void authenticated_withUserLogContext_sendsCorrectLog() throws Exception {
            Member member = buildMember(1L);
            setUpSecurityContext(member);
            when(joinPoint.getArgs()).thenReturn(new Object[]{(UserLogContext) () -> 10L});

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            UserLog log = capturePublishedUserLog();
            assertThat(log.getRefId()).isEqualTo(10L);
            assertThat(log.getActionType()).isEqualTo(ActionType.PERFORMANCE_VIEW);
            assertThat(log.getRefType()).isEqualTo(RefType.PERFORMANCE);
            assertThat(log.getGender()).isEqualTo(Gender.MALE);
        }

        @Test
        @DisplayName("미인증 상태 → outbox 발행 없음")
        void unauthenticated_doesNotSend() throws Exception {
            when(joinPoint.getArgs()).thenReturn(new Object[]{});

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            verifyNoInteractions(userLogBuffer);
        }

        @Test
        @DisplayName("회원 정보는 DB를 다시 읽지 않고 인증 principal(Redis 캐시 복원본) 값을 그대로 쓴다")
        void usesPrincipalMember_withoutReloading() throws Exception {
            Member member = buildMember(1L);
            setUpSecurityContext(member);
            when(joinPoint.getArgs()).thenReturn(new Object[]{(UserLogContext) () -> 10L});

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            UserLog log = capturePublishedUserLog();
            assertThat(log.getGender()).isEqualTo(member.getGender());
            assertThat(log.getRegion()).isEqualTo(member.getRegion());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  refId 결정
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("refId 결정")
    class RefIdResolutionTests {

        @BeforeEach
        void setUpMember() throws Exception {
            Member member = buildMember(1L);
            setUpSecurityContext(member);
        }

        @Test
        @DisplayName("UserLogContext 인자가 있으면 getRefId() 값을 사용한다")
        void userLogContext_usesGetRefId() throws Exception {
            when(joinPoint.getArgs()).thenReturn(new Object[]{(UserLogContext) () -> 99L});

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            assertThat(capturePublishedUserLog().getRefId()).isEqualTo(99L);
        }

        @Test
        @DisplayName("UserLogContext 없고 Long 인자 있으면 Long 인자를 refId로 사용한다")
        void noUserLogContext_fallsBackToLongArg() throws Exception {
            when(joinPoint.getArgs()).thenReturn(new Object[]{77L});

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            assertThat(capturePublishedUserLog().getRefId()).isEqualTo(77L);
        }

        @Test
        @DisplayName("인자가 아무것도 없으면 refId는 null이고 로그는 발행된다")
        void noArgs_refIdNullButStillSends() throws Exception {
            when(joinPoint.getArgs()).thenReturn(new Object[]{});

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            assertThat(capturePublishedUserLog().getRefId()).isNull();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  DeviceType 결정
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("DeviceType 결정")
    class DeviceTypeTests {

        private Member member;

        @BeforeEach
        void setUp() throws Exception {
            member = buildMember(1L);
            setUpSecurityContext(member);
            when(joinPoint.getArgs()).thenReturn(new Object[]{});
        }

        @Test
        @DisplayName("iOS User-Agent → DeviceType.IOS")
        void iosUserAgent_returnsIos() throws Exception {
            setRequestContext("Multicket/1.0.0 (iOS)");

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            assertThat(capturePublishedUserLog().getDeviceType()).isEqualTo(DeviceType.IOS);
        }

        @Test
        @DisplayName("Android User-Agent → DeviceType.ANDROID")
        void androidUserAgent_returnsAndroid() throws Exception {
            setRequestContext("Mozilla/5.0 (Linux; Android 14)");

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            assertThat(capturePublishedUserLog().getDeviceType()).isEqualTo(DeviceType.ANDROID);
        }

        @Test
        @DisplayName("Windows User-Agent → DeviceType.WEB")
        void windowsUserAgent_returnsWeb() throws Exception {
            setRequestContext("Mozilla/5.0 (Windows NT 10.0)");

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            assertThat(capturePublishedUserLog().getDeviceType()).isEqualTo(DeviceType.WEB);
        }

        @Test
        @DisplayName("User-Agent 헤더 없음 → DeviceType.WEB")
        void noUserAgent_returnsWeb() throws Exception {
            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            assertThat(capturePublishedUserLog().getDeviceType()).isEqualTo(DeviceType.WEB);
        }

        private void setRequestContext(String userAgentHeader) {
            MockHttpServletRequest mockReq = new MockHttpServletRequest();
            mockReq.addHeader("User-Agent", userAgentHeader);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(mockReq));
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  COUNTRY_TAB_CLICK MetaData
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("COUNTRY_TAB_CLICK — CountryTabClickMetaData 생성")
    class CountryTabClickTests {

        @BeforeEach
        void setUpMember() throws Exception {
            Member member = buildMember(1L);
            setUpSecurityContext(member);
        }

        @Test
        @DisplayName("OverseaPageRequest의 countryTag가 있으면 countryCode에 enum name이 담긴다")
        void withCountry_metaDataHasCountryCode() throws Exception {
            OverseaPageRequest req = new OverseaPageRequest();
            ReflectionTestUtils.setField(req, "countryTag", CountryTag.US);
            when(joinPoint.getArgs()).thenReturn(new Object[]{req});

            userLogAop.logUserAction(joinPoint, countryTabClickAnnotation(), null);

            CountryTabClickMetaData meta = (CountryTabClickMetaData) capturePublishedUserLog().getMetaData();
            assertThat(meta.getCountryCode()).isEqualTo("US");
        }

        @Test
        @DisplayName("OverseaPageRequest의 countryTag가 null이면 countryCode도 null이다")
        void withNullCountry_metaDataCountryCodeIsNull() throws Exception {
            OverseaPageRequest req = new OverseaPageRequest();
            when(joinPoint.getArgs()).thenReturn(new Object[]{req});

            userLogAop.logUserAction(joinPoint, countryTabClickAnnotation(), null);

            CountryTabClickMetaData meta = (CountryTabClickMetaData) capturePublishedUserLog().getMetaData();
            assertThat(meta.getCountryCode()).isNull();
        }

        @Test
        @DisplayName("actionType이 COUNTRY_TAB_CLICK으로 기록된다")
        void actionTypeIsCountryTabClick() throws Exception {
            when(joinPoint.getArgs()).thenReturn(new Object[]{new OverseaPageRequest()});

            userLogAop.logUserAction(joinPoint, countryTabClickAnnotation(), null);

            assertThat(capturePublishedUserLog().getActionType()).isEqualTo(ActionType.COUNTRY_TAB_CLICK);
        }
    }

    // GLOBAL_PERFORMANCE_CLICK/GlobalPerformanceClickMetaData 관련 테스트는 해외 공연 상세 조회
    // 제거와 함께 삭제됨(task.md 5-1) — UserLogAop.java, ActionType.java, MetaData.java 참고.

    // ════════════════════════════════════════════════════════════════════
    //  버퍼 적재 검증
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("버퍼 적재 검증")
    class BufferAppendTests {

        @Test
        @DisplayName("트랜잭션이 없으면 Redis 버퍼에 바로 넣는다(outbox는 UserLogFlushScheduler가 묶음으로 적재)")
        void withoutTransaction_appendsImmediately() throws Exception {
            Member member = buildMember(1L);
            setUpSecurityContext(member);
            when(joinPoint.getArgs()).thenReturn(new Object[]{});

            userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);

            verify(userLogBuffer).append(any(UserLog.class));
        }

        @Test
        @DisplayName("트랜잭션 안이면 커밋 이후에만 넣는다 — 롤백되면 로그를 남기지 않는다")
        void withinTransaction_appendsOnlyAfterCommit() throws Exception {
            Member member = buildMember(1L);
            setUpSecurityContext(member);
            when(joinPoint.getArgs()).thenReturn(new Object[]{});
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null);
                verifyNoInteractions(userLogBuffer);

                org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                        .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
                verify(userLogBuffer).append(any(UserLog.class));
            } finally {
                org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        @DisplayName("버퍼(Redis) 적재가 실패해도 조회 응답을 실패시키지 않는다")
        void bufferFailure_doesNotPropagate() throws Exception {
            Member member = buildMember(1L);
            setUpSecurityContext(member);
            when(joinPoint.getArgs()).thenReturn(new Object[]{});
            org.mockito.Mockito.doThrow(new RuntimeException("Redis 연결 실패")).when(userLogBuffer).append(any());

            org.assertj.core.api.Assertions.assertThatCode(
                    () -> userLogAop.logUserAction(joinPoint, performanceViewAnnotation(), null))
                    .doesNotThrowAnyException();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  헬퍼
    // ════════════════════════════════════════════════════════════════════

    private Member buildMember(Long id) {
        Member member = Member.builder()
                .email("test@test.com")
                .nickName("테스트")
                .gender(Gender.MALE)
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(member, "id", id);
        return member;
    }

    private void setUpSecurityContext(Member member) {
        CustomUserDetail userDetail = new CustomUserDetail(member);
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                userDetail, null, userDetail.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}

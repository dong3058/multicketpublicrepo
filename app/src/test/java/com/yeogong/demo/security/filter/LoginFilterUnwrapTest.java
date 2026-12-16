package com.yeogong.demo.security.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.exception.LoginFailureCode;
import com.yeogong.demo.exception.MailAuthError;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * DaoAuthenticationProvider가 UserDetailsService의 예외를 InternalAuthenticationServiceException으로 감싸 던지면
 * Spring Security가 ERROR 로그와 스택트레이스를 남기고 로그인 실패 코드도 잃는다 — attemptAuthentication이
 * 감싸진 의도된 로그인 실패(NonMemberException/MailAuthError)를 벗겨서 다시 던지는지 확인한다.
 */
@ExtendWith(MockitoExtension.class)
class LoginFilterUnwrapTest {

    @Mock private AuthenticationManager authenticationManager;
    @Mock private JwtUtility jwtUtility;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private MemberAdvanceRepository memberRepository;
    @Mock private DeviceTypeResolver deviceTypeResolver;
    @Mock private RefreshCookieSupport refreshCookieSupport;

    private LoginFilter loginFilter;

    @BeforeEach
    void setUp() {
        loginFilter = new LoginFilter(authenticationManager, new ObjectMapper(), jwtUtility,
                redisUserInfoService, memberRepository, deviceTypeResolver, refreshCookieSupport);
    }

    private MockHttpServletRequest loginRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
        request.setContent("{\"mail\":\"none@example.com\",\"password\":\"pw\"}".getBytes());
        return request;
    }

    @Test
    @DisplayName("감싸진 NonMemberException은 벗겨서 그대로 던진다(로그인 실패 코드 보존)")
    void wrappedNonMember_isUnwrapped() {
        NonMemberException cause = new NonMemberException("존재하지 않는 회원입니다", LoginFailureCode.MEMBER_NOT_FOUND);
        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenThrow(new InternalAuthenticationServiceException(cause.getMessage(), cause));

        assertThatThrownBy(() -> loginFilter.attemptAuthentication(loginRequest(), new MockHttpServletResponse()))
                .isSameAs(cause);
    }

    @Test
    @DisplayName("감싸진 MailAuthError도 벗겨서 그대로 던진다")
    void wrappedMailAuthError_isUnwrapped() {
        MailAuthError cause = new MailAuthError("이메일 인증부터 진행 해주세요", LoginFailureCode.EMAIL_NOT_VERIFIED);
        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenThrow(new InternalAuthenticationServiceException(cause.getMessage(), cause));

        assertThatThrownBy(() -> loginFilter.attemptAuthentication(loginRequest(), new MockHttpServletResponse()))
                .isSameAs(cause);
    }

    @Test
    @DisplayName("의도된 로그인 실패가 아닌 진짜 내부 오류는 감싸진 그대로 던진다")
    void wrappedUnexpectedError_isRethrownAsIs() {
        InternalAuthenticationServiceException internal =
                new InternalAuthenticationServiceException("DB 오류", new IllegalStateException("db down"));
        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class))).thenThrow(internal);

        assertThatThrownBy(() -> loginFilter.attemptAuthentication(loginRequest(), new MockHttpServletResponse()))
                .isSameAs(internal);
        assertThat(internal.getCause()).isInstanceOf(IllegalStateException.class);
    }
}

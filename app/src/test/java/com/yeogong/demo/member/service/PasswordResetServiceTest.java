package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.genre.port.GenrePort;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.PasswordResetRequest;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.yeogong.demo.util.CiHashUtil;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.client.RestTemplate;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

// 이메일 인증 코드 검증(@EmailVerified → EmailVerifiedAop)은 이 테스트가 직접 호출하는
// memberService.resetPassword()의 트랜잭션 바깥에서 AOP 프록시가 처리하므로, Mockito로 서비스를
// 단독 호출하는 이 테스트에서는 적용되지 않는다 — 플래그 소비 자체의 검증은 EmailVerifiedAopTest가 맡는다.
@ExtendWith(MockitoExtension.class)
class PasswordResetServiceTest {

    @Mock private MemberPort memberPort;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private RestTemplate authClient;
    @Mock private GenrePort genrePort;
    @Mock private CiHashUtil ciHashUtil;
    @Mock private MemberStatusTransitionService memberStatusTransitionService;

    @InjectMocks private MemberService memberService;

    private static final String EMAIL = "test@example.com";
    private static final String NEW_PASSWORD = "newPassword123!";

    @Nested
    @DisplayName("resetPassword — 비밀번호 재설정")
    class ResetPasswordTests {

        @Test
        @DisplayName("정상 요청 시 사용자가 입력한 새 비밀번호가 인코딩되어 저장된다 — 캐시가 쓰지 않는 필드라 이벤트는 발행하지 않는다")
        void resetPassword_validLocalMember_updatesPasswordWithoutPublishingEvent() {
            Member member = buildLocalMember(EMAIL, MemberStatus.COMPLETE);
            when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member));
            when(passwordEncoder.encode(NEW_PASSWORD)).thenReturn("encoded_new_pw");

            memberService.resetPassword(new PasswordResetRequest(EMAIL, NEW_PASSWORD));

            assertThat(member.getPassword()).isEqualTo("encoded_new_pw");
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        @Test
        @DisplayName("재설정하면 기존 비밀번호로 로그인돼 있던 모든 기기 세션을 끊는다")
        void resetPassword_logsOutAllDevices() {
            Member member = buildLocalMember(EMAIL, MemberStatus.COMPLETE);
            when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member));
            when(passwordEncoder.encode(NEW_PASSWORD)).thenReturn("encoded_new_pw");

            memberService.resetPassword(new PasswordResetRequest(EMAIL, NEW_PASSWORD));

            verify(redisUserInfoService).logOutAllDevices(member.getId());
        }

        @Test
        @DisplayName("존재하지 않는 이메일이면 RuntimeException 발생")
        void resetPassword_memberNotFound_throwsRuntimeException() {
            when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> memberService.resetPassword(new PasswordResetRequest(EMAIL, NEW_PASSWORD)))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("존재하지 않는 회원");

            verifyNoInteractions(outboxEventPublisher);
        }

        @Test
        @DisplayName("탈퇴한 회원이면 RuntimeException 발생")
        void resetPassword_deletedMember_throwsRuntimeException() {
            Member deleted = buildLocalMember(EMAIL, MemberStatus.DELETED);
            when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(deleted));

            assertThatThrownBy(() -> memberService.resetPassword(new PasswordResetRequest(EMAIL, NEW_PASSWORD)))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("불가능");

            verifyNoInteractions(outboxEventPublisher);
        }

        @Test
        @DisplayName("OAuth 회원(KAKAO)이면 RuntimeException 발생")
        void resetPassword_oauthMember_throwsRuntimeException() {
            Member oauthMember = buildOAuthMember(EMAIL, LoginType.KAKAO);
            when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(oauthMember));

            assertThatThrownBy(() -> memberService.resetPassword(new PasswordResetRequest(EMAIL, NEW_PASSWORD)))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("불가능");

            verifyNoInteractions(outboxEventPublisher);
        }

        @Test
        @DisplayName("새 비밀번호는 passwordEncoder로 인코딩되어 저장된다")
        void resetPassword_newPasswordIsEncoded() {
            Member member = buildLocalMember(EMAIL, MemberStatus.COMPLETE);
            when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(member));
            when(passwordEncoder.encode(anyString())).thenReturn("$2a$encoded$hash");

            memberService.resetPassword(new PasswordResetRequest(EMAIL, NEW_PASSWORD));

            assertThat(member.getPassword()).isEqualTo("$2a$encoded$hash");
            verify(passwordEncoder).encode(NEW_PASSWORD);
        }

        @Test
        @DisplayName("FROZEN 상태 회원은 동결을 먼저 풀어야 하므로 재설정이 거부되고 비밀번호는 바뀌지 않는다")
        void resetPassword_frozenMember_isRejected() {
            Member frozen = buildLocalMember(EMAIL, MemberStatus.FROZEN);
            String before = frozen.getPassword();
            when(memberPort.findByEmail(EMAIL)).thenReturn(Optional.of(frozen));

            assertThatThrownBy(() -> memberService.resetPassword(new PasswordResetRequest(EMAIL, NEW_PASSWORD)))
                    .isInstanceOf(com.yeogong.demo.exception.AccessForbiddenException.class);

            assertThat(frozen.getPassword()).isEqualTo(before);
            verify(redisUserInfoService, never()).logOutAllDevices(any());
        }
    }

    // ──────────────── helpers ────────────────

    private Member buildLocalMember(String email, MemberStatus status) {
        return Member.builder()
                .email(email)
                .nickName("테스트유저")
                .password("old_encoded_pw")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(status)
                .build();
    }

    private Member buildOAuthMember(String email, LoginType loginType) {
        return Member.builder()
                .email(email)
                .nickName("소셜유저")
                .loginType(loginType)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .build();
    }
}

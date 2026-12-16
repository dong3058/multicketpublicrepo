package com.yeogong.demo.mail.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.domain.FreezeReason;
import com.yeogong.demo.exception.AccessForbiddenException;
import com.yeogong.demo.exception.AccountFrozenException;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MailServicePasswordResetTest {

    private static final String EMAIL = "test@example.com";

    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private MemberPort memberPort;

    @InjectMocks private MailService mailService;

    @Test
    @DisplayName("인증 성공이면 예외 없이 끝나고 계정은 동결하지 않는다")
    void success_doesNothingElse() {
        when(redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(EMAIL, "123456"))
                .thenReturn(RedisUserInfoService.PASSWORD_RESET_VERIFIED);

        assertThatCode(() -> mailService.checkAuthCodeForPasswordReset(EMAIL, "123456")).doesNotThrowAnyException();

        verify(memberPort, never()).freezeMemberByEmail(EMAIL, FreezeReason.PASSWORD_RESET_FAILURE);
    }

    @Test
    @DisplayName("코드 불일치면 남은 기회를 알려주는 IllegalArgumentException, 동결하지 않는다")
    void mismatch_throwsWithRemaining() {
        when(redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(EMAIL, "000000")).thenReturn(2L);

        assertThatThrownBy(() -> mailService.checkAuthCodeForPasswordReset(EMAIL, "000000"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("남은 기회 3회");

        verify(memberPort, never()).freezeMemberByEmail(EMAIL, FreezeReason.PASSWORD_RESET_FAILURE);
    }

    @Test
    @DisplayName("동결 계정은 재설정용 인증도, 일반 인증도 403으로 막히고 Redis 검증 자체를 시도하지 않는다")
    void frozenMember_blockedForVerify() {
        Member frozen = Member.builder().email(EMAIL).memberStatus(MemberStatus.FROZEN).build();
        when(memberPort.findByEmail(EMAIL)).thenReturn(java.util.Optional.of(frozen));

        assertThatThrownBy(() -> mailService.checkAuthCodeForPasswordReset(EMAIL, "123456"))
                .isInstanceOf(AccessForbiddenException.class);
        assertThatThrownBy(() -> mailService.checkAuthCode(EMAIL, "123456"))
                .isInstanceOf(AccessForbiddenException.class);

        verifyNoInteractions(redisUserInfoService);
    }

    @Test
    @DisplayName("5회 실패(잠금 신호)면 계정을 동결하고 AccountFrozenException")
    void locked_freezesMember() {
        when(redisUserInfoService.checkAuthCodeAndMarkPasswordResetVerified(EMAIL, "000000"))
                .thenReturn(RedisUserInfoService.PASSWORD_RESET_LOCKED);

        assertThatThrownBy(() -> mailService.checkAuthCodeForPasswordReset(EMAIL, "000000"))
                .isInstanceOf(AccountFrozenException.class);

        verify(memberPort).freezeMemberByEmail(EMAIL, FreezeReason.PASSWORD_RESET_FAILURE);
    }
}

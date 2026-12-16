package com.yeogong.demo.member.repository;

import com.yeogong.demo.member.domain.FreezeReason;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.member.service.MemberStatusTransitionService;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemberAdvanceRepositoryFreezeTest {

    private static final String EMAIL = "test@example.com";

    @Mock private MemberRepository memberRepository;
    @Mock private MemberStatusTransitionService memberStatusTransitionService;
    @Mock private MemberCacheRefresher memberCacheRefresher;
    @Mock private RedisUserInfoService redisUserInfoService;

    @InjectMocks private MemberAdvanceRepository memberAdvanceRepository;

    private Member member(MemberStatus status) {
        Member member = Member.builder().email(EMAIL).memberStatus(status).build();
        ReflectionTestUtils.setField(member, "id", 7L);
        return member;
    }

    @Test
    @DisplayName("COMPLETE 회원을 동결하면 상태 전이, 모든 기기 세션 삭제, 회원 캐시 갱신이 일어난다")
    void freeze_complete_logsOutAllDevices() {
        Member member = member(MemberStatus.COMPLETE);
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        memberAdvanceRepository.freezeMemberByEmail(EMAIL, FreezeReason.LOGIN_FAILURE);

        verify(memberStatusTransitionService).transition(member, MemberEvent.FREEZE);
        verify(redisUserInfoService).logOutAllDevices(7L);
        verify(memberCacheRefresher).refreshAfterCommit(7L);
        assertThat(member.getLastFrozenReason()).isEqualTo(FreezeReason.LOGIN_FAILURE);
        assertThat(member.getLastFrozenAt()).isNotNull();
    }

    @Test
    @DisplayName("비밀번호 재설정 실패로 동결하면 사유를 PASSWORD_RESET_FAILURE로 남긴다")
    void freeze_passwordResetFailure_recordsReason() {
        Member member = member(MemberStatus.COMPLETE);
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(member));

        memberAdvanceRepository.freezeMemberByEmail(EMAIL, FreezeReason.PASSWORD_RESET_FAILURE);

        assertThat(member.getLastFrozenReason()).isEqualTo(FreezeReason.PASSWORD_RESET_FAILURE);
    }

    @Test
    @DisplayName("이미 동결됐거나 COMPLETE가 아닌 회원은 건드리지 않는다")
    void freeze_nonComplete_doesNothing() {
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(member(MemberStatus.FROZEN)));

        memberAdvanceRepository.freezeMemberByEmail(EMAIL, FreezeReason.LOGIN_FAILURE);

        verify(memberStatusTransitionService, never()).transition(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(redisUserInfoService, never()).logOutAllDevices(org.mockito.ArgumentMatchers.any());
    }
}

package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MemberCacheRefresherTest {

    private static final Long MEMBER_ID = 1L;

    @Mock private MemberPort memberPort;
    @Mock private RedisUserInfoService redisUserInfoService;
    @Mock private PlatformTransactionManager transactionManager;
    @Spy private ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks private MemberCacheRefresher refresher;

    @Test
    @DisplayName("트랜잭션 밖에서 호출하면 즉시 DB 최신 회원을 읽어 캐시에 쓴다")
    void refreshAfterCommit_noTransaction_writesCacheImmediately() {
        Member member = new Member();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(member));

        refresher.refreshAfterCommit(MEMBER_ID);

        verify(redisUserInfoService).setRedisUserInfo(eq(MEMBER_ID), anyString());
        verify(redisUserInfoService, never()).evictMemberInfo(any());
    }

    @Test
    @DisplayName("회원 row가 없으면(하드 삭제 등) 캐시를 지운다")
    void refreshAfterCommit_memberMissing_evictsCache() {
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.empty());

        refresher.refreshAfterCommit(MEMBER_ID);

        verify(redisUserInfoService).evictMemberInfo(MEMBER_ID);
        verify(redisUserInfoService, never()).setRedisUserInfo(any(), anyString());
    }

    @Test
    @DisplayName("캐시 갱신에 실패하면 예외를 밖으로 던지지 않고 캐시를 지워 다음 요청이 DB에서 다시 채우게 한다")
    void refreshAfterCommit_redisFailure_evictsCacheWithoutThrowing() {
        Member member = new Member();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(member));
        doThrow(new RuntimeException("redis down")).when(redisUserInfoService).setRedisUserInfo(any(), anyString());

        refresher.refreshAfterCommit(MEMBER_ID);

        verify(redisUserInfoService).evictMemberInfo(MEMBER_ID);
    }

    @Test
    @DisplayName("트랜잭션 안에서 호출하면 커밋 전에는 갱신하지 않고 afterCommit에서 실행한다")
    void refreshAfterCommit_inTransaction_defersUntilAfterCommit() {
        Member member = new Member();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        lenient().when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(member));
        TransactionSynchronizationManager.initSynchronization();
        try {
            refresher.refreshAfterCommit(MEMBER_ID);
            verifyNoInteractions(redisUserInfoService);

            assertTrue(TransactionSynchronizationManager.getSynchronizations().size() == 1);
            TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCommit());

            verify(redisUserInfoService).setRedisUserInfo(eq(MEMBER_ID), anyString());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}

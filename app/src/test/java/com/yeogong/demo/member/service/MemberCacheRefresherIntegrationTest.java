package com.yeogong.demo.member.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MemberCacheRefresher가 실제 Postgres/Redis에서 커밋 이후에만 캐시를 쓰고, JwtAuthFilter가 읽는 형태
 * (Member JSON)로 저장하며, 회원 row가 사라지면 캐시를 지우는지 확인한다.
 */
@SpringBootTest
@ActiveProfiles("test")
class MemberCacheRefresherIntegrationTest {

    @Autowired private MemberCacheRefresher memberCacheRefresher;
    @Autowired private MemberRepository memberRepository;
    @Autowired private RedisUserInfoService redisUserInfoService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ObjectMapper objectMapper;

    @MockBean private KopisScheduler kopisScheduler;

    private TransactionTemplate tx;
    private Long memberId;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        Member member = Member.builder()
                .email("cache-" + UUID.randomUUID() + "@example.com")
                .nickName("캐시테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        memberId = memberRepository.save(member).getId();
        redisUserInfoService.evictMemberInfo(memberId);
    }

    @AfterEach
    void cleanup() {
        redisUserInfoService.evictMemberInfo(memberId);
        memberRepository.deleteById(memberId);
    }

    @Test
    @DisplayName("트랜잭션 안에서 호출하면 커밋 전에는 캐시가 비어 있고, 커밋 후에 변경된 값이 JSON으로 저장된다")
    void refreshAfterCommit_writesCacheOnlyAfterCommit() throws Exception {
        String[] beforeCommit = new String[1];

        tx.executeWithoutResult(status -> {
            Member member = memberRepository.findById(memberId).orElseThrow();
            member.updateContactInfo("홍길동", "01012345678");
            memberCacheRefresher.refreshAfterCommit(memberId);
            beforeCommit[0] = redisUserInfoService.getUserInfo(memberId);
        });

        assertThat(beforeCommit[0]).isNull();
        String cached = redisUserInfoService.getUserInfo(memberId);
        assertThat(cached).isNotNull();
        Member restored = objectMapper.readValue(cached, Member.class);
        assertThat(restored.getName()).isEqualTo("홍길동");
        assertThat(restored.getPhoneNumber()).isEqualTo("01012345678");
    }

    @Test
    @DisplayName("롤백되면 캐시를 쓰지 않는다")
    void refreshAfterCommit_rollback_doesNotWriteCache() {
        tx.executeWithoutResult(status -> {
            Member member = memberRepository.findById(memberId).orElseThrow();
            member.updateContactInfo("롤백", "01000000000");
            memberCacheRefresher.refreshAfterCommit(memberId);
            status.setRollbackOnly();
        });

        assertThat(redisUserInfoService.getUserInfo(memberId)).isNull();
    }

    @Test
    @DisplayName("회원 row가 삭제되면 남아 있던 캐시를 지운다")
    void refreshAfterCommit_memberDeleted_evictsCache() {
        redisUserInfoService.setRedisUserInfo(memberId, "{\"stale\":true}");

        tx.executeWithoutResult(status -> {
            memberRepository.deleteById(memberId);
            memberCacheRefresher.refreshAfterCommit(memberId);
        });

        assertThat(redisUserInfoService.getUserInfo(memberId)).isNull();
    }
}

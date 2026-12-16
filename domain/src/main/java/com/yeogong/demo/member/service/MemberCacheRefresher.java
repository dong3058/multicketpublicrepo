package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.port.MemberAuthStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 회원 변경이 커밋된 직후 Redis 회원 캐시를 outbox(CDC)를 거치지 않고 바로 갱신한다.
 *
 * <p>호출 시점이 트랜잭션 안이면 커밋 이후(afterCommit)에, 트랜잭션 밖이면 즉시 실행한다. 커밋 전에
 * 갱신하면 그 사이 {@code JwtAuthFilter}가 옛 상태를 다시 캐싱할 수 있고, 롤백되면 캐시만 새 값이
 * 되기 때문이다. 갱신은 새 읽기 전용 트랜잭션에서 DB 최신 커밋 값을 다시 읽어 수행한다(호출 트랜잭션의
 * 영속성 컨텍스트가 벌크 UPDATE 이전의 낡은 엔티티를 들고 있을 수 있어서).</p>
 *
 * <p>갱신에 실패하면 캐시 키를 지운다 — {@code JwtAuthFilter.getMemberInfo()}가 캐시 미스일 때 DB에서
 * 다시 읽어 채우므로, 낡은 값이 남는 것보다 안전하다. 지우기까지 실패하면 에러 로그만 남긴다.</p>
 *
 * <p>회원 row가 사라진 경우(가입 반려 하드 삭제 등)에도 캐시를 지운다.</p>
 */
@Slf4j
@Service
public class MemberCacheRefresher {

    private final MemberPort memberPort;
    private final MemberAuthStore redisUserInfoService;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;

    // MemberPort의 구현체(MemberPersistenceAdapter)가 감싸는 MemberAdvanceRepository가 다시 이 빈을
    // 주입받으므로, 바로 주입하면 순환 참조로 기동이 실패한다. 실제 조회는 커밋 이후에만 일어나므로
    // 지연 프록시로 받아 순환을 끊는다.
    public MemberCacheRefresher(@Lazy MemberPort memberPort, MemberAuthStore redisUserInfoService,
                                ObjectMapper objectMapper, PlatformTransactionManager transactionManager) {
        this.memberPort = memberPort;
        this.redisUserInfoService = redisUserInfoService;
        this.objectMapper = objectMapper;
        this.transactionManager = transactionManager;
    }

    public void refreshAfterCommit(Long memberId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    refreshNow(memberId);
                }
            });
        } else {
            refreshNow(memberId);
        }
    }

    private void refreshNow(Long memberId) {
        try {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            template.setReadOnly(true);
            template.executeWithoutResult(status -> {
                Member member = memberPort.findById(memberId).orElse(null);
                if (member == null) {
                    redisUserInfoService.evictMemberInfo(memberId);
                    return;
                }
                try {
                    // JwtAuthFilter가 이 캐시를 Member.class로 역직렬화하므로 엔티티 원본을 캐싱한다.
                    redisUserInfoService.setRedisUserInfo(memberId, objectMapper.writeValueAsString(member));
                } catch (Exception e) {
                    throw new IllegalStateException("회원 캐시 직렬화 실패 - memberId: " + memberId, e);
                }
            });
        } catch (Exception e) {
            log.warn("회원 캐시 즉시 갱신 실패 - 캐시를 삭제해 다음 요청이 DB에서 다시 채우게 합니다. memberId={}", memberId, e);
            try {
                redisUserInfoService.evictMemberInfo(memberId);
            } catch (Exception evictFailure) {
                log.error("회원 캐시 삭제까지 실패 - 낡은 캐시가 남을 수 있음. memberId={}", memberId, evictFailure);
            }
        }
    }
}

package com.yeogong.demo.userlog.service;

import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.userlog.UserLog;
import com.yeogong.demo.userlog.port.UserLogBuffer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * Redis 버퍼({@link UserLogBuffer})에 모인 조회 로그를 outbox에 묶음으로 적재한다 — {@code UserLogFlushScheduler}가
 * 주기적으로 호출한다.
 *
 * <p>예전에는 로그인 회원의 공연 목록·상세·해외 목록 조회마다 요청 안에서 outbox INSERT가 1번씩 나가, 부하 시
 * DB 커넥션 점유의 큰 몫을 차지했다(outbox_event id가 IDENTITY라 JDBC 배치도 안 된다). 지금은 요청이 Redis에만
 * 쓰고, 여기서 {@link #CHUNK_SIZE}건씩 한 outbox 행({@code USER_LOG_BATCH})으로 묶어 적재한다 — 이후 CDC → MQ →
 * user_log bulk insert 흐름은 그대로다.</p>
 *
 * <p>버퍼에서 꺼낸 뒤 outbox 적재 트랜잭션이 실패하면 꺼낸 로그를 버퍼에 되돌려 다음 주기에 다시 처리한다.</p>
 */
@Slf4j
@Service
public class UserLogFlushService {

    /** outbox 행 하나에 담는 최대 로그 수 — payload 크기(로그 1건 약 0.3KB)와 소비 측 bulk insert 크기를 함께 고려. */
    static final int CHUNK_SIZE = 500;

    private final UserLogBuffer userLogBuffer;
    private final OutboxEventPublisher outboxEventPublisher;
    private final TransactionTemplate transactionTemplate;

    public UserLogFlushService(UserLogBuffer userLogBuffer, OutboxEventPublisher outboxEventPublisher,
                               PlatformTransactionManager transactionManager) {
        this.userLogBuffer = userLogBuffer;
        this.outboxEventPublisher = outboxEventPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /** 버퍼를 비워 outbox에 적재하고, 적재한 로그 수를 돌려준다. */
    public int flush() {
        List<UserLog> logs = userLogBuffer.drainAll();
        if (logs.isEmpty()) {
            return 0;
        }
        try {
            transactionTemplate.executeWithoutResult(status -> {
                for (int from = 0; from < logs.size(); from += CHUNK_SIZE) {
                    List<UserLog> chunk = logs.subList(from, Math.min(from + CHUNK_SIZE, logs.size()));
                    outboxEventPublisher.publish(OutboxEventType.USER_LOG_BATCH, List.copyOf(chunk));
                }
            });
        } catch (RuntimeException e) {
            userLogBuffer.restore(logs);
            log.warn("[UserLog] outbox 적재 실패 — {}건을 버퍼에 되돌림", logs.size(), e);
            throw e;
        }
        log.info("[UserLog] 버퍼 {}건을 outbox에 적재", logs.size());
        return logs.size();
    }
}

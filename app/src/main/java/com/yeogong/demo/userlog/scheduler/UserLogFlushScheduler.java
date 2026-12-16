package com.yeogong.demo.userlog.scheduler;

import com.yeogong.demo.userlog.service.UserLogFlushService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Redis에 모인 조회 로그를 30초마다 outbox로 옮긴다({@link UserLogFlushService}).
 * fixedDelay라 이전 실행이 끝난 뒤 30초를 쉰다 — 적재가 오래 걸려도 겹쳐 실행되지 않는다. 인스턴스가 여러 대여도
 * 버퍼 비우기가 원자적이라 같은 로그를 두 번 적재하지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserLogFlushScheduler {

    private final UserLogFlushService userLogFlushService;

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void flush() {
        try {
            userLogFlushService.flush();
        } catch (RuntimeException e) {
            // 실패한 로그는 서비스가 버퍼에 되돌려 두었으므로 다음 주기에 다시 시도한다.
            log.warn("[UserLog] 주기 적재 실패 — 다음 주기에 재시도", e);
        }
    }
}

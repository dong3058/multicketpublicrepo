package com.yeogong.demo.notice.redis;

import com.yeogong.demo.notice.service.NoticeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 애플리케이션 기동 시 DB에 남아있는 활성 긴급 공지(APP_UPDATE/URGENT/MAINTENANCE, 만료 전)를 Redis에
 * 미리 적재한다. Redis 캐시는 TTL로만 채워지는 구조라 재기동 직후에는 비어 있는데, 그 상태로 두면 첫
 * 폴링 요청이 DB로 폴백되고 나서야 캐시가 채워진다 — 그 한 번의 DB 왕복을 없애기 위한 워밍업이다.
 *
 * NoticeService.getActiveUrgentNotices() 자체가 "캐시 미스면 DB 조회 후 write-back" 로직을 갖고
 * 있으므로, 기동 시 이 메서드를 한 번 호출하는 것만으로 적재가 끝난다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class NoticeRedisInitializer implements ApplicationRunner {

    private final NoticeService noticeService;

    @Override
    public void run(ApplicationArguments args) {
        int count = noticeService.getActiveUrgentNotices().size();
        log.info("긴급 공지 Redis 캐시 적재 완료 — {}건", count);
    }
}

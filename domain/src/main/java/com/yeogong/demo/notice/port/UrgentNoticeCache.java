package com.yeogong.demo.notice.port;

import com.yeogong.demo.notice.dto.NoticeResponse;
import java.util.List;
import java.util.Optional;

/**
 * 긴급 공지 목록 캐시(Redis).
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code NoticeRedisService}이다.</p>
 */
public interface UrgentNoticeCache {

    void saveUrgentNotices(List<NoticeResponse> responses);

    void saveUrgentNoticesIfAbsent(List<NoticeResponse> responses);

    void evictUrgentNotice();

    Optional<List<NoticeResponse>> getUrgentNotices();
}

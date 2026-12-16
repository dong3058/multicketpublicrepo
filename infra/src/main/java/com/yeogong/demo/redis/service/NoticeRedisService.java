package com.yeogong.demo.redis.service;

import com.yeogong.demo.notice.port.UrgentNoticeCache;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.notice.dto.NoticeResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * 긴급 공지(APP_UPDATE/URGENT/MAINTENANCE) 폴링 조회용 캐시.
 *
 * <p>사용자 요청으로 "만료 안 된 것 중 최신 1건"이 아니라 "만료 안 된 것 전부"를 반환하도록 바뀌면서,
 * 캐시도 단건이 아니라 리스트를 JSON 배열로 직렬화해 키 하나에 저장한다. TTL은 리스트에 담긴 항목들
 * 중 가장 먼저 만료되는(expireDate가 가장 이른) 시점까지로 맞춘다 — 그 시점이 지나면 리스트의 구성이
 * 바뀌어야 하므로(그 항목이 빠져야 함) 캐시 자체를 통째로 무효화하는 게 맞다. 리스트가 비어 있을
 * 때는 기준으로 삼을 만료 시각이 없으므로 {@link #EMPTY_LIST_TTL}을 쓴다 — 새 공지가 생기면 어차피
 * saveNotice()가 evictUrgentNotice()로 캐시를 비우므로, 이 TTL은 "혹시 eviction을 놓쳤을 때"의
 * 안전망일 뿐이다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NoticeRedisService implements UrgentNoticeCache {

    private static final String URGENT_NOTICE_KEY = "notice:urgent";
    private static final Duration EMPTY_LIST_TTL = Duration.ofHours(24);
    private static final TypeReference<List<NoticeResponse>> NOTICE_LIST_TYPE = new TypeReference<>() {
    };

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    /** 긴급 공지 목록을 캐시에 저장한다(무조건 덮어쓰기) — 관리자가 등록/수정/삭제했을 때 캐시를 비우는 용도로 쓰인다. */
    @Override
    public void saveUrgentNotices(List<NoticeResponse> responses) {
        write(responses, (json, ttlSeconds) ->
                stringRedisTemplate.opsForValue().set(URGENT_NOTICE_KEY, json, ttlSeconds, TimeUnit.SECONDS));
    }

    /**
     * 캐시 미스 시 DB 조회 결과로 캐시를 채우는 write-back 전용 메서드. {@link #saveUrgentNotices}와
     * 달리 이미 키가 존재하면 덮어쓰지 않는다(SETNX) — 폴링 특성상 캐시가 비어 있는 순간(재기동 직후 등)
     * 다수의 요청이 동시에 캐시 미스로 DB를 조회한 뒤 한꺼번에 캐시에 쓰려고 몰릴 수 있는데, 그중 먼저
     * 도착한 한 건만 쓰이게 하면 되고 나머지는 굳이 다시 쓸 필요가 없기 때문이다.
     */
    @Override
    public void saveUrgentNoticesIfAbsent(List<NoticeResponse> responses) {
        write(responses, (json, ttlSeconds) ->
                stringRedisTemplate.opsForValue().setIfAbsent(URGENT_NOTICE_KEY, json, ttlSeconds, TimeUnit.SECONDS));
    }

    /** TTL 계산(가장 이른 expireDate 기준, 비어 있으면 EMPTY_LIST_TTL) + 직렬화 후, 실제 Redis 쓰기 방식(set vs setIfAbsent)만 호출부가 정한다. */
    private void write(List<NoticeResponse> responses, BiConsumer<String, Long> redisWrite) {
        if (responses == null) {
            return;
        }
        long ttlSeconds = calculateTtlSeconds(responses);
        if (ttlSeconds <= 0) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(responses);
            redisWrite.accept(json, ttlSeconds);
        } catch (JsonProcessingException e) {
            // 캐시 저장 실패는 DB(source of truth)에는 영향이 없으므로 폴링 조회 시 DB 폴백으로 커버된다.
            log.warn("긴급 공지 목록 Redis 직렬화 실패 — size={}", responses.size(), e);
        }
    }

    private long calculateTtlSeconds(List<NoticeResponse> responses) {
        Optional<LocalDateTime> earliestExpireDate = responses.stream()
                .map(NoticeResponse::getExpireDate)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder());
        if (earliestExpireDate.isEmpty()) {
            return EMPTY_LIST_TTL.getSeconds();
        }
        return Duration.between(LocalDateTime.now(), earliestExpireDate.get()).getSeconds();
    }

    // 관리자가 공고를 등록/수정/삭제했을 때 캐시를 무효화하는 용도. 그 변경이 지금
    // 캐시에 실려 있는 리스트의 구성에 영향을 주는지까지는 따지지 않고(키가 단일 리스트라 확인
    // 비용 대비 이득이 적음) 무조건 비운다 — 다음 폴링 요청이 DB를 다시 조회해 정답으로 채워
    // 넣는다(캐시 미스 시 write-back 로직은 NoticeService.getActiveUrgentNotices에 이미 있음).
    @Override
    public void evictUrgentNotice() {
        stringRedisTemplate.delete(URGENT_NOTICE_KEY);
    }

    /** 캐시 조회. 미스(키 없음/TTL 만료/역직렬화 실패) 시 empty — 호출부가 DB로 폴백한다. */
    @Override
    public Optional<List<NoticeResponse>> getUrgentNotices() {
        String json = stringRedisTemplate.opsForValue().get(URGENT_NOTICE_KEY);
        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, NOTICE_LIST_TYPE));
        } catch (JsonProcessingException e) {
            log.warn("긴급 공지 목록 Redis 역직렬화 실패 — DB로 폴백", e);
            return Optional.empty();
        }
    }
}

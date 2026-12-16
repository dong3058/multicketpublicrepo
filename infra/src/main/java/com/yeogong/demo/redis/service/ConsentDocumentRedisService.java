package com.yeogong.demo.redis.service;

import com.yeogong.demo.consent.port.ConsentDocumentCache;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.consent.dto.ConsentDocumentResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * 공개 "현재 약관 문서 목록"(GET /consent-document) 캐시.
 * NoticeRedisService(긴급 공지 캐시)와 동일한 구조다: 관리자가 문서를 등록/교체하는 빈도는 낮고
 * (약관은 자주 안 바뀜) 조회는 온보딩·앱 실행마다 잦을 수 있어, Redis에 리스트 하나로 캐시해 둔다.
 * TTL은 만료 개념이 없으므로(약관 문서 자체엔 유효기간이 없음) 고정값을 쓰고, 실제 갱신은 등록 시
 * outbox → CDC → RabbitMqManager를 거쳐 {@link #evictCurrentDocuments(Long)}가 호출되는 것으로
 * 처리한다 — TTL은 "혹시 eviction을 놓쳤을 때"의 안전망일 뿐이다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ConsentDocumentRedisService implements ConsentDocumentCache {

    private static final String CURRENT_DOCUMENTS_KEY = "consent-document:current";
    private static final Duration TTL = Duration.ofHours(24);
    private static final TypeReference<List<ConsentDocumentResponse>> LIST_TYPE = new TypeReference<>() {
    };

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final RedisUserInfoService redisUserInfoService;

    @Override

    public void saveCurrentDocuments(List<ConsentDocumentResponse> responses) {
        try {
            String json = objectMapper.writeValueAsString(responses);
            stringRedisTemplate.opsForValue().set(CURRENT_DOCUMENTS_KEY, json, TTL.getSeconds(), TimeUnit.SECONDS);
        } catch (JsonProcessingException e) {
            // 캐시 저장 실패는 DB(source of truth)에는 영향이 없으므로 다음 조회가 DB 폴백으로 커버한다.
            log.warn("약관 문서 목록 Redis 직렬화 실패", e);
        }
    }

    /**
     * 관리자가 문서를 새로 등록/교체했을 때 호출한다. "현재 문서 목록" 캐시를 지우는 것과 별개로,
     * 그 교체로 동의 상태가 바뀔 수 있는 회원들의 정보 캐시(RedisUserInfoService의
     * {@code member-info-key-*})도 세대를 올려 직전 세대만 무효화한다 — 어떤 memberId가 실제로
     * 영향받았는지는 resetAgreedByType()의 반환값(건수)만으로 알 수 없어 여전히 특정 id를 골라내지는
     * 않지만, 이제는 "그 세대에 실제로 캐시가 있던 회원"으로 범위가 좁혀진다(예전엔 회원 전체가
     * 대상이었다). {@code generation}은 이 교체로 새로 생성된 {@code ConsentCacheGeneration}의
     * id(ConsentDocumentService.register() 참고) — 세대 숫자만 넘기고 캐시 키 포맷 자체는
     * {@link RedisUserInfoService#rotateMemberInfoGeneration}에 완전히 캡슐화되어 있다.
     */
    @Override
    public void evictCurrentDocuments(Long generation) {
        stringRedisTemplate.unlink(CURRENT_DOCUMENTS_KEY);
        redisUserInfoService.rotateMemberInfoGeneration(generation);
    }

    /** 캐시 조회. 미스(키 없음/역직렬화 실패) 시 empty — 호출부가 DB로 폴백한다. */
    @Override
    public Optional<List<ConsentDocumentResponse>> getCurrentDocuments() {
        String json = stringRedisTemplate.opsForValue().get(CURRENT_DOCUMENTS_KEY);
        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, LIST_TYPE));
        } catch (JsonProcessingException e) {
            log.warn("약관 문서 목록 Redis 역직렬화 실패 — DB로 폴백", e);
            return Optional.empty();
        }
    }
}

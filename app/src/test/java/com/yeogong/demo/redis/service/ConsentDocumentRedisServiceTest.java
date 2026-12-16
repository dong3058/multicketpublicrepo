package com.yeogong.demo.redis.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.consent.ConsentCacheGenerationRepository;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.dto.ConsentDocumentResponse;
import com.yeogong.demo.util.jwt.JwtUtility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 Redis(localhost:6379) 연결 기반 통합 테스트 — {@link ConsentDocumentRedisService},
 * 특히 {@link RedisUserInfoService#rotateMemberInfoGeneration}에 위임하는
 * {@code evictCurrentDocuments(Long)}(task.md 3차 지시 — 회원 정보 캐시를 세대별로 구분해 SCAN+UNLINK
 * 대상을 "직전 세대"로만 좁힌다).
 *
 * <p>{@code NoticeRedisServiceTest}와 달리 {@code DemoApplication.class}를 컨텍스트에 포함하지
 * 않는다 — 그걸 포함하면 전체 컴포넌트 스캔으로 {@code RabbitMqManager}까지 기동되어 RabbitMQ
 * 연결이 필요해지는데, 이 테스트는 Redis 동작만 검증하면 되므로 {@link RedisConfig} + 이 서비스가
 * 실제로 의존하는 {@link RedisUserInfoService}/{@link JwtUtility} + {@link JacksonAutoConfiguration}만으로
 * 좁혀 RabbitMQ 없이도 실행되게 했다. 직접 만든 {@code new ObjectMapper()}가 아니라 실제 운영
 * 코드가 쓰는 것과 같은 자동설정을 그대로 가져다 쓴 이유는 {@link ConsentDocumentResponse}처럼
 * all-args 생성자만 있고 기본 생성자/setter가 없는 DTO는
 * {@code jackson-module-parameter-names}(Spring Boot Jackson 자동설정이 기본 등록)가 있어야
 * 생성자 파라미터명으로 역직렬화할 수 있기 때문이다 — 이 모듈 없이는 저장은 되지만(직렬화는
 * getter만 있으면 됨) 조회 시 역직렬화가 실패해 캐시 미스로 처리된다.</p>
 */
@SpringBootTest(classes = {
        JacksonAutoConfiguration.class, RedisConfig.class,
        ConsentDocumentRedisService.class, RedisUserInfoService.class, JwtUtility.class})
@ActiveProfiles("test")
class ConsentDocumentRedisServiceTest {

    private static final String CURRENT_DOCUMENTS_KEY = "consent-document:current";
    // 실제 코드가 참조하는 것과 동일한 접두사(RedisUserInfoService.userInfoKey)를 그대로 써서
    // 테스트가 실제 SCAN 패턴과 어긋나지 않게 한다.
    private static final String MEMBER_INFO_KEY_PREFIX = RedisUserInfoService.userInfoKey;

    @Autowired private ConsentDocumentRedisService consentDocumentRedisService;
    @Autowired private StringRedisTemplate stringRedisTemplate;
    // RedisUserInfoService가 생성자 의존성으로 요구해서 컨텍스트 기동용으로 목을 둔다 — 세대
    // 조회가 처음 한 번 콜드스타트로 이 빈을 호출할 수 있지만(기본값 Optional.empty() → 세대 0),
    // 이 테스트들은 매번 evictCurrentDocuments()로 기준 세대를 직접 못박아 두므로 그 반환값이
    // 무엇이든 검증에는 영향이 없다.
    @MockBean private ConsentCacheGenerationRepository consentCacheGenerationRepository;

    @AfterEach
    void cleanup() {
        stringRedisTemplate.delete(CURRENT_DOCUMENTS_KEY);
        Set<String> leftover = stringRedisTemplate.keys(MEMBER_INFO_KEY_PREFIX + "*");
        if (leftover != null && !leftover.isEmpty()) {
            stringRedisTemplate.delete(leftover);
        }
    }

    private ConsentDocumentResponse buildResponse(Long id, ConsentType type) {
        return new ConsentDocumentResponse(id, type, "내용", new BigDecimal("1.0"), false);
    }

    private String memberInfoKey(long generation, long memberId) {
        return MEMBER_INFO_KEY_PREFIX + generation + "-" + memberId;
    }

    @Nested
    @DisplayName("saveCurrentDocuments → getCurrentDocuments — round-trip")
    class RoundTripTests {

        @Test
        @DisplayName("저장한 목록을 그대로 조회할 수 있다")
        void saveThenGet_returnsSameData() {
            List<ConsentDocumentResponse> responses = List.of(
                    buildResponse(1L, ConsentType.SERVICE_TERMS),
                    buildResponse(2L, ConsentType.MARKETING));

            consentDocumentRedisService.saveCurrentDocuments(responses);
            Optional<List<ConsentDocumentResponse>> result = consentDocumentRedisService.getCurrentDocuments();

            assertThat(result).isPresent();
            assertThat(result.get()).extracting(ConsentDocumentResponse::getId).containsExactly(1L, 2L);
        }

        @Test
        @DisplayName("키가 없으면 empty를 반환한다")
        void get_whenKeyAbsent_returnsEmpty() {
            Optional<List<ConsentDocumentResponse>> result = consentDocumentRedisService.getCurrentDocuments();

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("TTL이 설정된다")
        void save_setsTtl() {
            consentDocumentRedisService.saveCurrentDocuments(List.of(buildResponse(1L, ConsentType.SERVICE_TERMS)));

            Long ttlSeconds = stringRedisTemplate.getExpire(CURRENT_DOCUMENTS_KEY, TimeUnit.SECONDS);

            assertThat(ttlSeconds).isNotNull();
            assertThat(ttlSeconds).isGreaterThan(0);
        }
    }

    @Nested
    @DisplayName("evictCurrentDocuments(generation) — 세대 전환 + 직전 세대만 SCAN+pipeline UNLINK")
    class EvictTests {

        @Test
        @DisplayName("문서 목록 캐시를 지운다")
        void evict_removesDocumentCache() {
            consentDocumentRedisService.saveCurrentDocuments(List.of(buildResponse(1L, ConsentType.SERVICE_TERMS)));

            consentDocumentRedisService.evictCurrentDocuments(1L);

            assertThat(consentDocumentRedisService.getCurrentDocuments()).isEmpty();
        }

        @Test
        @DisplayName("직전 세대의 member-info-key만 지운다")
        void evict_removesOnlyPreviousGenerationKeys() {
            // RedisUserInfoService는 싱글턴이라(세대 상태는 이제 Redis가 아니라 그 빈의 로컬
            // 캐시+DB에 있음) 다른 테스트가 남긴 세대와 섞이지 않도록 기준 세대를 0으로 못박는다.
            consentDocumentRedisService.evictCurrentDocuments(0L);
            stringRedisTemplate.opsForValue().set(memberInfoKey(0, 1001), "{\"id\":1001}");
            stringRedisTemplate.opsForValue().set(memberInfoKey(0, 1002), "{\"id\":1002}");

            consentDocumentRedisService.evictCurrentDocuments(1L);

            assertThat(stringRedisTemplate.hasKey(memberInfoKey(0, 1001))).isFalse();
            assertThat(stringRedisTemplate.hasKey(memberInfoKey(0, 1002))).isFalse();
        }

        @Test
        @DisplayName("세대 전환 이후 이미 새 세대로 쓰인 키는 지우지 않는다")
        void evict_doesNotTouchNewGenerationKeys() {
            consentDocumentRedisService.evictCurrentDocuments(1L); // 기준 세대를 1로 못박는다
            // 세대 전환이 끝나기 전에 이미 새 세대(2) 키로 쓰인 경우를 흉내낸다 — 이 키는
            // evictCurrentDocuments(2)가 지우는 "직전 세대(1)" 패턴과 무관해야 한다.
            stringRedisTemplate.opsForValue().set(memberInfoKey(2, 2001), "{\"id\":2001}");

            consentDocumentRedisService.evictCurrentDocuments(2L);

            assertThat(stringRedisTemplate.hasKey(memberInfoKey(2, 2001))).isTrue();
        }

        @Test
        @DisplayName("패턴과 무관한 다른 키는 지우지 않는다")
        void evict_doesNotTouchUnrelatedKeys() {
            String unrelatedKey = "member-refresh-sessions-9999";
            stringRedisTemplate.opsForValue().set(unrelatedKey, "some-session-data");

            consentDocumentRedisService.evictCurrentDocuments(1L);

            assertThat(stringRedisTemplate.hasKey(unrelatedKey)).isTrue();
            stringRedisTemplate.delete(unrelatedKey);
        }

        @Test
        @DisplayName("애플리케이션 버퍼(500)보다 많은 키가 있어도 SCAN 커서 루프가 끝까지 돌아 직전 세대 전부 지운다")
        void evict_handlesMoreKeysThanScanCountHint() {
            consentDocumentRedisService.evictCurrentDocuments(0L); // 기준 세대를 0으로 못박는다
            int seedCount = 550;
            IntStream.range(0, seedCount).forEach(i ->
                    stringRedisTemplate.opsForValue().set(memberInfoKey(0, 9_000_000L + i), "v"));

            consentDocumentRedisService.evictCurrentDocuments(1L);

            long remaining = IntStream.range(0, seedCount)
                    .filter(i -> Boolean.TRUE.equals(stringRedisTemplate.hasKey(memberInfoKey(0, 9_000_000L + i))))
                    .count();
            assertThat(remaining).isZero();
        }

        @Test
        @DisplayName("캐시/회원 정보 키가 전혀 없어도 예외 없이 동작한다")
        void evict_whenNothingCached_doesNotThrow() {
            consentDocumentRedisService.evictCurrentDocuments(1L);

            assertThat(consentDocumentRedisService.getCurrentDocuments()).isEmpty();
        }
    }
}

package com.yeogong.demo.redis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.consent.ConsentCacheGeneration;
import com.yeogong.demo.consent.ConsentCacheGenerationRepository;
import com.yeogong.demo.fcm.FcmPlatform;
import com.yeogong.demo.redis.dto.FcmAttachResult;
import com.yeogong.demo.redis.dto.SessionEntry;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.util.jwt.JwtUtility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * multilogin 후속 — 회원별 refresh 세션 리스트를 조회/갱신할 때마다 이미 JWT 만료된 세션을
 * {@code purgeExpiredSessions}(private, {@link RedisUserInfoService#isActiveSession}/
 * {@link RedisUserInfoService#setLoginUserInfo}를 통해 검증)로 청소하는지 확인한다. 세션 리스트 키
 * 자체의 TTL은 로그인마다 갱신되므로(§11) 개별 refresh 토큰의 30일 수명보다 리스트가 더 오래
 * 살아남을 수 있는데, 그 사이에 낀 만료 세션이 MAX_LOGIN_SESSIONS 한도를 부당하게 차지하면 안 된다.
 *
 * <p>fcm 토큰 세션 연동(docs/FCM_TOKEN_SESSION_DEV.md) 이후 리스트 원소는 refresh 토큰 문자열이
 * 아니라 {@link SessionEntry}를 JSON으로 직렬화한 값이라, 여기서도 그 형태로 목을 세팅한다.</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RedisUserInfoServiceTest {

    private static final Long MEMBER_ID = 1L;
    private static final String SESSION_KEY = "member-refresh-sessions-" + MEMBER_ID;
    private static final String EXPIRED_TOKEN = "expired-token";
    private static final String LIVE_TOKEN = "live-token";
    private static final String GARBAGE_JSON = "not-a-json-session-entry";

    @Mock private RedisTemplate<String, String> redisTemplate;
    @Mock private StringRedisTemplate stringRedisTemplate;
    @Mock private JwtUtility jwtUtility;
    @Mock private ListOperations<String, String> listOperations;
    @Mock private ValueOperations<String, String> redisValueOperations;
    @Mock private ConsentCacheGenerationRepository consentCacheGenerationRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private RedisUserInfoService redisUserInfoService;

    @BeforeEach
    void setUp() {
        redisUserInfoService = new RedisUserInfoService(
                redisTemplate, jwtUtility, objectMapper, stringRedisTemplate, consentCacheGenerationRepository);
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(redisTemplate.opsForValue()).thenReturn(redisValueOperations);
        // currentGeneration()의 유일한 source of truth. 대부분의 테스트는 세대 자체에 관심이
        // 없으니 기본값(행 없음 → 0)으로 비워두고, 필요한 테스트만 개별적으로 재스텁한다(LENIENT).
        when(consentCacheGenerationRepository.findTopByOrderByIdDesc()).thenReturn(Optional.empty());
    }

    private String sessionJson(String refreshToken) {
        return sessionJson(refreshToken, null, null);
    }

    private String sessionJson(String refreshToken, String fcmToken, FcmPlatform platform) {
        try {
            return objectMapper.writeValueAsString(new SessionEntry(refreshToken, fcmToken, platform));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("isActiveSession — 만료된 세션은 LREM으로 지우고, 요청한 토큰이 살아있으면 true를 반환한다")
    void isActiveSession_purgesExpired_andFindsLiveRequestedToken() {
        String expiredJson = sessionJson(EXPIRED_TOKEN);
        String liveJson = sessionJson(LIVE_TOKEN);
        when(listOperations.range(SESSION_KEY, 0, -1)).thenReturn(List.of(expiredJson, liveJson));
        when(jwtUtility.isExpire(EXPIRED_TOKEN)).thenReturn(true);
        when(jwtUtility.isExpire(LIVE_TOKEN)).thenReturn(false);

        boolean result = redisUserInfoService.isActiveSession(MEMBER_ID, LIVE_TOKEN);

        assertThat(result).isTrue();
        verify(listOperations).remove(SESSION_KEY, 0, expiredJson);
        verify(listOperations, never()).remove(SESSION_KEY, 0, liveJson);
    }

    @Test
    @DisplayName("isActiveSession — 요청한 토큰 자체가 만료된 경우, 정리되고 나면 false를 반환한다")
    void isActiveSession_returnsFalse_whenRequestedTokenIsExpired() {
        String expiredJson = sessionJson(EXPIRED_TOKEN);
        when(listOperations.range(SESSION_KEY, 0, -1)).thenReturn(List.of(expiredJson));
        when(jwtUtility.isExpire(EXPIRED_TOKEN)).thenReturn(true);

        boolean result = redisUserInfoService.isActiveSession(MEMBER_ID, EXPIRED_TOKEN);

        assertThat(result).isFalse();
        verify(listOperations).remove(SESSION_KEY, 0, expiredJson);
    }

    @Test
    @DisplayName("isActiveSession — 파싱 자체가 안 되는 값(JSON이 아닌 값 등)도 만료로 간주해 정리한다")
    void isActiveSession_treatsUnparsableSession_asExpired() {
        String liveJson = sessionJson(LIVE_TOKEN);
        when(listOperations.range(SESSION_KEY, 0, -1)).thenReturn(List.of(GARBAGE_JSON, liveJson));
        when(jwtUtility.isExpire(LIVE_TOKEN)).thenReturn(false);

        boolean result = redisUserInfoService.isActiveSession(MEMBER_ID, LIVE_TOKEN);

        assertThat(result).isTrue();
        verify(listOperations).remove(SESSION_KEY, 0, GARBAGE_JSON);
    }

    @Test
    @DisplayName("setLoginUserInfo — Lua 스크립트 실행 전에 만료된 세션을 먼저 정리한다")
    void setLoginUserInfo_purgesExpiredSessions_beforeRunningLuaScript() {
        String expiredJson = sessionJson(EXPIRED_TOKEN);
        when(listOperations.range(SESSION_KEY, 0, -1)).thenReturn(List.of(expiredJson));
        when(jwtUtility.isExpire(EXPIRED_TOKEN)).thenReturn(true);

        redisUserInfoService.setLoginUserInfo(MEMBER_ID, "{}", "new-refresh-token");

        verify(listOperations).remove(SESSION_KEY, 0, expiredJson);
        verify(stringRedisTemplate).execute(
                any(DefaultRedisScript.class), anyList(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("setLoginUserInfo — 회원 정보 캐시 TTL은 1일, 세션 리스트 TTL은 30일로 따로 넘긴다")
    void setLoginUserInfo_passesSeparateTtls() {
        redisUserInfoService.setLoginUserInfo(MEMBER_ID, "{}", "new-refresh-token");

        verify(stringRedisTemplate).execute(
                any(DefaultRedisScript.class), anyList(), eq("{}"), any(),
                eq(String.valueOf(TimeUnit.DAYS.toSeconds(30L))),
                eq(String.valueOf(RedisUserInfoService.MAX_LOGIN_SESSIONS)),
                eq(String.valueOf(TimeUnit.DAYS.toSeconds(1L))),
                eq(String.valueOf(MEMBER_ID)), eq("fcm-token-owner-"));
    }

    @Test
    @DisplayName("setRedisUserInfo — 남은 TTL이 없으면 1일로 세팅한다")
    void setRedisUserInfo_defaultsToOneDay_whenNoTtl() {
        when(redisTemplate.getExpire("member-info-key-0-" + MEMBER_ID, TimeUnit.SECONDS)).thenReturn(-2L);

        redisUserInfoService.setRedisUserInfo(MEMBER_ID, "{}");

        verify(redisValueOperations).set("member-info-key-0-" + MEMBER_ID, "{}",
                TimeUnit.DAYS.toSeconds(1L), TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("purgeExpiredSessions — 만료 세션에 붙어 있던 fcm 토큰의 역인덱스도 그 회원 소유일 때 함께 지운다")
    void isActiveSession_clearsFcmOwnerIndex_whenExpiredSessionOwnsIt() {
        String expiredJson = sessionJson(EXPIRED_TOKEN, "fcm-1", FcmPlatform.ANDROID);
        when(listOperations.range(SESSION_KEY, 0, -1)).thenReturn(List.of(expiredJson));
        when(jwtUtility.isExpire(EXPIRED_TOKEN)).thenReturn(true);
        when(stringRedisTemplate.opsForValue()).thenReturn(redisValueOperations);
        when(redisValueOperations.get("fcm-token-owner-fcm-1")).thenReturn(String.valueOf(MEMBER_ID));

        redisUserInfoService.isActiveSession(MEMBER_ID, LIVE_TOKEN);

        verify(stringRedisTemplate).delete("fcm-token-owner-fcm-1");
    }

    @Test
    @DisplayName("purgeExpiredSessions — 역인덱스가 이미 다른 회원 소유면 건드리지 않는다")
    void isActiveSession_keepsFcmOwnerIndex_whenOwnedByAnotherMember() {
        String expiredJson = sessionJson(EXPIRED_TOKEN, "fcm-1", FcmPlatform.ANDROID);
        when(listOperations.range(SESSION_KEY, 0, -1)).thenReturn(List.of(expiredJson));
        when(jwtUtility.isExpire(EXPIRED_TOKEN)).thenReturn(true);
        when(stringRedisTemplate.opsForValue()).thenReturn(redisValueOperations);
        when(redisValueOperations.get("fcm-token-owner-fcm-1")).thenReturn("999");

        redisUserInfoService.isActiveSession(MEMBER_ID, LIVE_TOKEN);

        verify(stringRedisTemplate, never()).delete("fcm-token-owner-fcm-1");
    }

    @Test
    @DisplayName("setLoginUserInfo — 살아있는 세션만 있으면 아무것도 지우지 않는다")
    void setLoginUserInfo_doesNotPurge_whenAllSessionsAreLive() {
        String liveJson = sessionJson(LIVE_TOKEN);
        when(listOperations.range(SESSION_KEY, 0, -1)).thenReturn(List.of(liveJson));
        when(jwtUtility.isExpire(LIVE_TOKEN)).thenReturn(false);

        redisUserInfoService.setLoginUserInfo(MEMBER_ID, "{}", "new-refresh-token");

        verify(listOperations, never()).remove(any(), anyLong(), any());
    }

    // ── getFcmSendTargets(List<Long>) — 파이프라인 bulk 조회 ──────────────────────────

    @Test
    @DisplayName("getFcmSendTargets(bulk) — 파이프라인 결과를 회원별로 매핑하고, fcm 토큰이 없는 세션/회원은 걸러낸다")
    @SuppressWarnings("unchecked")
    void getFcmSendTargets_bulk_mapsPipelinedResultsPerMember_andFiltersNoToken() {
        Long memberWithToken = 10L;
        Long memberWithoutToken = 20L;
        String withTokenJson = sessionJson(LIVE_TOKEN, "fcm-1", FcmPlatform.ANDROID);
        String withoutTokenJson = sessionJson(LIVE_TOKEN);

        when(stringRedisTemplate.executePipelined(any(RedisCallback.class)))
                .thenReturn(List.of(List.of(withTokenJson), List.of(withoutTokenJson)));
        when(jwtUtility.isExpire(LIVE_TOKEN)).thenReturn(false);

        Map<Long, List<SessionEntry>> result =
                redisUserInfoService.getFcmSendTargets(List.of(memberWithToken, memberWithoutToken));

        assertThat(result).containsOnlyKeys(memberWithToken);
        assertThat(result.get(memberWithToken)).extracting(SessionEntry::fcmToken).containsExactly("fcm-1");
    }

    @Test
    @DisplayName("getFcmSendTargets(bulk) — 파이프라인으로 읽어온 결과 중 만료된 세션은 함께 정리(LREM)한다")
    @SuppressWarnings("unchecked")
    void getFcmSendTargets_bulk_purgesExpiredSessionsFromPipelinedResult() {
        Long memberId = 10L;
        String expiredJson = sessionJson(EXPIRED_TOKEN, "fcm-1", FcmPlatform.ANDROID);
        when(stringRedisTemplate.executePipelined(any(RedisCallback.class)))
                .thenReturn(List.of(List.of(expiredJson)));
        when(jwtUtility.isExpire(EXPIRED_TOKEN)).thenReturn(true);
        when(stringRedisTemplate.opsForValue()).thenReturn(redisValueOperations);

        Map<Long, List<SessionEntry>> result = redisUserInfoService.getFcmSendTargets(List.of(memberId));

        assertThat(result).isEmpty();
        verify(listOperations).remove("member-refresh-sessions-" + memberId, 0, expiredJson);
    }

    @Test
    @DisplayName("getFcmSendTargets(bulk) — memberIds가 비어있으면 파이프라인을 실행하지 않고 빈 Map을 반환한다")
    void getFcmSendTargets_bulk_emptyMemberIds_skipsPipeline() {
        Map<Long, List<SessionEntry>> result = redisUserInfoService.getFcmSendTargets(List.of());

        assertThat(result).isEmpty();
        verify(stringRedisTemplate, never()).executePipelined(any(RedisCallback.class));
    }

    // ── attachFcmToken / detachFcmToken — Lua 스크립트 원자적 처리 ────────────────────
    // 실제 Lua 실행 결과(세션 리스트를 실제로 갱신하는지)는 Mockito로 검증할 수 없으므로(스크립트 자체는
    // Redis 서버가 실행), 여기서는 RedisUserInfoService가 stringRedisTemplate.execute에 올바른 스크립트/
    // 키/인자를 넘기는지, 그리고 반환된 비트마스크를 FcmAttachResult로 올바르게 해석하는지만 검증한다.

    @Test
    @DisplayName("attachFcmToken — 비트마스크 3(세션 발견 + 소유권 이전)을 FcmAttachResult로 올바르게 해석한다")
    @SuppressWarnings("unchecked")
    void attachFcmToken_decodesBitmask_sessionFoundAndOwnershipTransferred() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any(), any(), any(), any(), any()))
                .thenReturn(3L);

        FcmAttachResult result = redisUserInfoService.attachFcmToken(MEMBER_ID, LIVE_TOKEN, "fcm-1", FcmPlatform.ANDROID);

        assertThat(result.sessionFound()).isTrue();
        assertThat(result.ownershipTransferred()).isTrue();
        verify(stringRedisTemplate).execute(any(DefaultRedisScript.class),
                eq(List.of("fcm-token-owner-fcm-1", SESSION_KEY)),
                eq("fcm-1"), eq("ANDROID"), eq(LIVE_TOKEN), eq(String.valueOf(MEMBER_ID)), any(), any());
    }

    @Test
    @DisplayName("attachFcmToken — 비트마스크 1(세션 발견, 소유권 이전은 아님)을 올바르게 해석한다")
    @SuppressWarnings("unchecked")
    void attachFcmToken_decodesBitmask_sessionFoundOnly() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1L);

        FcmAttachResult result = redisUserInfoService.attachFcmToken(MEMBER_ID, LIVE_TOKEN, "fcm-1", FcmPlatform.WEB);

        assertThat(result.sessionFound()).isTrue();
        assertThat(result.ownershipTransferred()).isFalse();
    }

    @Test
    @DisplayName("attachFcmToken — 비트마스크 0(세션 못 찾음)을 올바르게 해석한다")
    @SuppressWarnings("unchecked")
    void attachFcmToken_decodesBitmask_sessionNotFound() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0L);

        FcmAttachResult result = redisUserInfoService.attachFcmToken(MEMBER_ID, LIVE_TOKEN, "fcm-1", FcmPlatform.IOS);

        assertThat(result.sessionFound()).isFalse();
        assertThat(result.ownershipTransferred()).isFalse();
    }

    @Test
    @DisplayName("detachFcmToken — 역인덱스 키와 fcmToken을 Lua 스크립트에 그대로 넘긴다")
    @SuppressWarnings("unchecked")
    void detachFcmToken_callsLuaScript_withOwnerKeyAndToken() {
        redisUserInfoService.detachFcmToken("fcm-1");

        verify(stringRedisTemplate).execute(any(DefaultRedisScript.class),
                eq(List.of("fcm-token-owner-fcm-1")), eq("fcm-1"), any());
    }

    @Test
    @DisplayName("isFcmTokenValid — 역인덱스 키가 존재하면 유효, 없으면 무효로 판단한다")
    void isFcmTokenValid_reflectsOwnerIndexExistence() {
        when(stringRedisTemplate.hasKey("fcm-token-owner-fcm-1")).thenReturn(true);
        when(stringRedisTemplate.hasKey("fcm-token-owner-fcm-2")).thenReturn(false);

        assertThat(redisUserInfoService.isFcmTokenValid("fcm-1")).isTrue();
        assertThat(redisUserInfoService.isFcmTokenValid("fcm-2")).isFalse();
    }

    // ── member-info-key 세대 부여 — task.md 3차 지시(약관 캐시 세대 분리) ──────────────
    // 세대 상태는 DB(ConsentCacheGenerationRepository) + generationLocalCache 하나뿐이다 —
    // 단일 인스턴스라 Redis에 별도 포인터를 둘 필요가 없다(RedisUserInfoService 클래스 주석 참고).

    private ConsentCacheGeneration generationWithId(long id) {
        ConsentCacheGeneration generation = mock(ConsentCacheGeneration.class);
        when(generation.getId()).thenReturn(id);
        return generation;
    }

    @Test
    @DisplayName("getUserInfo — DB에 세대 행이 하나도 없으면 세대 0으로 간주해 member-info-key-0-{id}를 조회한다")
    void getUserInfo_usesGenerationZero_whenNoGenerationRowExists() {
        redisUserInfoService.getUserInfo(MEMBER_ID);

        verify(redisValueOperations).get("member-info-key-0-" + MEMBER_ID);
    }

    @Test
    @DisplayName("getUserInfo — DB의 최신 세대 행(id)을 그대로 캐시 키에 쓴다")
    void getUserInfo_usesLatestGenerationRowFromDb() {
        ConsentCacheGeneration latest = generationWithId(42L);
        when(consentCacheGenerationRepository.findTopByOrderByIdDesc()).thenReturn(Optional.of(latest));

        redisUserInfoService.getUserInfo(MEMBER_ID);

        verify(redisValueOperations).get("member-info-key-42-" + MEMBER_ID);
    }

    @Test
    @DisplayName("setRedisUserInfo — 현재 세대값을 캐시 키에 붙인다")
    void setRedisUserInfo_buildsKeyWithCurrentGeneration() {
        ConsentCacheGeneration latest = generationWithId(5L);
        when(consentCacheGenerationRepository.findTopByOrderByIdDesc()).thenReturn(Optional.of(latest));
        when(redisTemplate.getExpire("member-info-key-5-" + MEMBER_ID, TimeUnit.SECONDS))
                .thenReturn(null);

        redisUserInfoService.setRedisUserInfo(MEMBER_ID, "{}");

        verify(redisValueOperations).set(eq("member-info-key-5-" + MEMBER_ID), eq("{}"), anyLong(), any());
    }

    @Test
    @DisplayName("evictMemberInfo — 현재 세대값을 붙인 키를 지운다")
    void evictMemberInfo_deletesKeyWithCurrentGeneration() {
        ConsentCacheGeneration latest = generationWithId(3L);
        when(consentCacheGenerationRepository.findTopByOrderByIdDesc()).thenReturn(Optional.of(latest));

        redisUserInfoService.evictMemberInfo(MEMBER_ID);

        verify(redisTemplate).delete("member-info-key-3-" + MEMBER_ID);
    }

    @Test
    @DisplayName("rotateMemberInfoGeneration — 현재(로컬 캐시) 세대를 직전 세대로 SCAN하고, 로컬 캐시를 새 값으로 즉시 갱신한다")
    void rotateMemberInfoGeneration_evictsPreviousGeneration_andUpdatesLocalCacheImmediately() {
        redisUserInfoService.getUserInfo(MEMBER_ID); // 로컬 캐시 워밍 — DB 폴백으로 0이 로드됨

        redisUserInfoService.rotateMemberInfoGeneration(9L);
        redisUserInfoService.getUserInfo(MEMBER_ID);

        verify(redisValueOperations).get("member-info-key-9-" + MEMBER_ID);
        verify(redisTemplate).execute(any(RedisCallback.class));
        // 최초 1회 DB 조회 이후로는 로컬 캐시(및 rotate의 put())만으로 해결된다 — 매 호출마다
        // DB를 왕복하지 않는다는 뜻.
        verify(consentCacheGenerationRepository, times(1)).findTopByOrderByIdDesc();
    }
}

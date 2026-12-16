package com.yeogong.demo.redis.service;

import com.yeogong.demo.member.port.MemberAuthStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.yeogong.demo.consent.ConsentCacheGeneration;
import com.yeogong.demo.consent.ConsentCacheGenerationRepository;
import com.yeogong.demo.fcm.FcmPlatform;
import com.yeogong.demo.redis.RedisLuaScript;
import com.yeogong.demo.redis.dto.FcmAttachResult;
import com.yeogong.demo.redis.dto.SessionEntry;
import com.yeogong.demo.util.jwt.JwtUtility;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.StringRedisConnection;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
@RequiredArgsConstructor
@Service
@Slf4j
public class RedisUserInfoService implements MemberAuthStore {
    private final RedisTemplate<String,String> redisTemplate;
    private final JwtUtility jwtUtility;
    private final ObjectMapper objectMapper;
    // 실제 키는 memberInfoKey(id)가 세대를 붙여 "member-info-key-{세대}-{id}"로 조립한다(이
    // 접두사 자체는 테스트가 실제 SCAN 패턴과 어긋나지 않게 참조할 수 있도록 package-private으로
    // 열어 둔다 — 같은 redis 패키지 테스트 전용).
    final static String userInfoKey="member-info-key-";
    // 회원별 refresh 세션을 FIFO 리스트로 묶는다: "member-refresh-sessions-{memberId}". 기기 구분은
    // OS(DeviceType)가 아니라 refresh 토큰 자체다 — 로그인마다 리스트 맨 뒤에 새 토큰을
    // 쌓고(RPUSH) 최근 MAX_LOGIN_SESSIONS개만 남기므로(LTRIM), 같은 OS라도 다른 기기에서 로그인하면
    // 별도 세션으로 공존하다가 그 회원의 세션이 이미 꽉 찼을 때만 가장 오래된 세션이 밀려난다.
    // member-info-key(회원 정보 캐시)는 기기와 무관하게 회원 하나당 하나만 두고 모든 세션이 공유한다.
    // 원소는 refresh 토큰 문자열이 아니라 SessionEntry를 JSON으로 직렬화한 값이다 — FCM 토큰이
    // "같은 기기/브라우저에 귀속"되는 특성을 반영해 세션(기기)마다 등록된 fcm 토큰·플랫폼을 함께
    // 묶어두기 위함이다(docs/FCM_TOKEN_SESSION_DEV.md 참고).
    private final static String userRefreshTokenKey="member-refresh-sessions-";
    // fcm 토큰 → 현재 소유 memberId 역인덱스. 세션 리스트만으로는 "이 fcm 토큰을 지금 누가 갖고
    // 있는가"를 알려면 전체 회원을 스캔해야 하므로, attachFcmToken/detachFcmToken이 이 키로 O(1)에
    // 이전 소유자를 찾아 그 세션에서 떼어낸다(소유권 이전, docs/FCM_TOKEN_SESSION_DEV.md 참고).
    private final static String fcmTokenOwnerKey = "fcm-token-owner-";
    private final static String authCodeKey="member-authcode-key-";
    private final static String verifiedEmailKey="member-verified-email-";
    // 비밀번호 재설정 전용 인증완료 플래그 — 회원가입/이메일 변경/동결 해제가 공유하는
    // verifiedEmailKey와 별도 네임스페이스를 써서, 다른 목적으로 받은 인증 완료 상태로
    // 비밀번호를 바꿀 수 없게 한다.
    private final static String passwordResetVerifiedKey="member-password-reset-verified-";
    private final static String passwordResetFailKey="member-password-reset-fail-";

    // 현재 인증코드에 대한 실패 횟수 — 코드가 새로 발급되면 지우고, 코드와 함께 만료된다.
    private final static String authCodeFailKey="member-authcode-fail-";
    // 동결 계정 인증코드 발송 횟수(1시간 구간).
    private final static String frozenAuthMailCountKey="member-frozen-authmail-count-";

    private static final long FROZEN_AUTH_CODE_TTL_SECONDS = TimeUnit.MINUTES.toSeconds(10);
    private final StringRedisTemplate stringRedisTemplate;
    // currentGeneration()의 source of truth — append-only라 최신 행(findTopByOrderByIdDesc)의
    // id가 곧 현재 세대다. 인스턴스가 하나뿐이라(단일 서버) Redis에 별도로 포인터를 적재해 여러
    // 인스턴스가 공유할 필요가 없다 — DB가 유일한 저장소이고, generationLocalCache는 그 위에 얹는
    // 순수 읽기 최적화다.
    private final ConsentCacheGenerationRepository consentCacheGenerationRepository;

    // refresh 세션 리스트·fcm 소유권 역인덱스 TTL — refresh JWT 수명(30일)과 맞춘다.
    private static final long LOGIN_SESSION_TTL_SECONDS = TimeUnit.DAYS.toSeconds(30L);
    // 회원 정보 캐시 TTL — access JWT 수명(1일)과 맞춘다. 캐시는 미스 시 JwtAuthFilter가 DB에서 다시
    // 채우므로 refresh 세션보다 짧아도 로그인 상태에는 영향이 없고, 오래된 값이 남는 기간만 줄어든다.
    private static final long MEMBER_INFO_TTL_SECONDS = TimeUnit.DAYS.toSeconds(1L);

    // evictKeysByPattern이 쓰는 SCAN COUNT 힌트이자 애플리케이션 버퍼 flush 기준치. 하나로
    // 맞춰 두면 "SCAN 한 번 → 그만큼 버퍼에 쌓임 → 그 자리에서 pipeline UNLINK" 흐름이 자연스럽다.
    private static final int SCAN_BATCH_SIZE = 500;
    // currentGeneration()이 매 요청마다 DB를 왕복하지 않도록 두는 JVM 로컬(Caffeine) 1차 캐시 —
    // 값 하나만 담으므로 maximumSize(1). TTL이 지나면 다음 접근이 동기적으로 DB에서 다시 로드한다
    // (loadGenerationFromDb). rotateMemberInfoGeneration은 이 캐시에 put()으로 즉시 새 값을
    // 반영한다 — 단일 인스턴스라 그 즉시 반영이 곧 전체(유일한) 상태 갱신이다.
    private static final Duration GENERATION_LOCAL_CACHE_TTL = Duration.ofSeconds(10);
    private static final String GENERATION_LOCAL_CACHE_KEY = "current";
    private final LoadingCache<String, Long> generationLocalCache = Caffeine.newBuilder()
            .expireAfterWrite(GENERATION_LOCAL_CACHE_TTL)
            .maximumSize(1)
            .build(key -> loadGenerationFromDb());

    /**
     * 로그인 성공 시 회원 정보 캐시 + 회원별 refresh 세션 FIFO 리스트를 원자적으로 갱신한다.
     * 세션이 이미 {@link #MAX_LOGIN_SESSIONS}개면 가장 오래된 세션이 자동으로 밀려난다(multilogin 1번).
     * Lua 스크립트를 실행하기 전에 이미 JWT 만료된 세션을 먼저 정리해서(purgeExpiredSessions), 죽은
     * 세션이 살아있는 세션을 밀어내지 않도록 한다 — 최대 개수 제한은 실제로 유효한 세션 기준이어야
     * 의미가 있다.
     */
    @Override
    public void setLoginUserInfo(Long id, String member, String refreshToken){
        purgeExpiredSessions(id);
        String entryJson = serialize(new SessionEntry(refreshToken, null, null));
        stringRedisTemplate.execute(new DefaultRedisScript<>(RedisLuaScript.setLoginUserInfo),
                List.of(memberInfoKey(id), sessionKey(id))
                ,member, entryJson, String.valueOf(LOGIN_SESSION_TTL_SECONDS), String.valueOf(MAX_LOGIN_SESSIONS),
                String.valueOf(MEMBER_INFO_TTL_SECONDS), String.valueOf(id), fcmTokenOwnerKey);
    }

    /**
     * 로그아웃 요청이 보낸 refresh 토큰 하나만 해당 회원의 세션 리스트에서 제거한다(multilogin 3번) —
     * 같은 계정의 다른 기기 세션·회원 정보 캐시는 유지한다. 그 세션에 fcm 토큰이 붙어 있었다면
     * 소유권 역인덱스도 함께 정리한다(그 인덱스가 여전히 이 회원을 가리킬 때만 — 이미 다른 기기로
     * 소유권이 넘어간 뒤라면 그 기기 쪽 정리를 덮어쓰지 않기 위해서다).
     */
    @Override
    public boolean logOutSession(Long id, String refreshToken){
        String key = sessionKey(id);
        List<String> raw = redisTemplate.opsForList().range(key, 0, -1);
        if (raw == null) {
            log.info("로그아웃 대상 세션 없음 - memberId={}, token={}", id, maskToken(refreshToken));
            return false;
        }
        for (String json : raw) {
            SessionEntry entry = deserialize(json);
            if (entry != null && refreshToken.equals(entry.refreshToken())) {
                redisTemplate.opsForList().remove(key, 0, json);
                if (entry.fcmToken() != null) {
                    clearOwnerIndexIfOwnedBy(entry.fcmToken(), id);
                }
                log.info("로그아웃 세션 제거 - memberId={}, token={}, fcm 토큰={}, 남은 세션={}",
                        id, maskToken(refreshToken),
                        entry.fcmToken() != null ? maskToken(entry.fcmToken()) : "없음", raw.size() - 1);
                return true;
            }
        }
        // 이미 로그아웃됐거나, 최대 기기 수 초과로 밀려났거나, 만료 정리된 세션이다.
        log.info("로그아웃 대상 세션 없음 - memberId={}, token={}, 현재 세션={}", id, maskToken(refreshToken), raw.size());
        return false;
    }

    /** 로그에 토큰 전체가 남지 않도록 뒤 6자리만 보여준다 — 어떤 세션인지 구분하는 용도로는 충분하다. */
    public static String maskToken(String token){
        if (token == null) {
            return "null";
        }
        return token.length() <= 6 ? "***" : "..." + token.substring(token.length() - 6);
    }

    /**
     * 회원 탈퇴 등 계정 자체가 사라지는 경우에 한해 그 회원의 모든 기기 세션을 정리한다. 세션에 붙어 있던
     * fcm 토큰의 소유권 역인덱스도 그 인덱스가 여전히 이 회원을 가리킬 때만 함께 지운다
     * ({@link RedisLuaScript#logOutAllDevices} — 조회와 삭제를 원자적으로 실행).
     */
    @Override
    public void logOutAllDevices(Long id){
        stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.logOutAllDevices, Long.class),
                List.of(memberInfoKey(id), sessionKey(id)),
                String.valueOf(id), fcmTokenOwnerKey);
    }

    /**
     * refresh 재발급/로그아웃 시 클라이언트가 보낸 토큰이 실제로 살아있는 세션인지 확인하는 데 쓴다.
     * 확인하는 김에 이미 만료된 세션이 눈에 띄면 같이 정리한다(purgeExpiredSessions) — 재로그인 없이
     * 오래 방치된 회원의 세션 리스트도 조회가 있을 때마다 조금씩 청소된다.
     */
    @Override
    public boolean isActiveSession(Long memberId, String refreshToken){
        return purgeExpiredSessions(memberId).stream()
                .anyMatch(entry -> entry.refreshToken().equals(refreshToken));
    }

    /**
     * FCM 토큰 등록({@code POST /api/fcm/token}) 시 호출한다. "FCM 토큰은 같은 기기/브라우저에
     * 귀속되고, 그 기기에서 로그인한 유저가 바뀌면 소유권도 넘어가야 한다"를 구현하는
     * 지점이다 — 역인덱스로 이 fcmToken의 이전 소유 세션(다른 회원일 수도, 같은 회원의 다른 기기일
     * 수도 있다)을 찾아 떼어낸 뒤, 이번 요청의 refreshToken이 가리키는 세션에 새로 붙인다.
     *
     * <p>"이전 소유 세션에서 떼어내기 + 이번 세션에 붙이기 + 역인덱스 갱신"을 전부
     * {@link RedisLuaScript#attachFcmToken} 하나로 원자적으로 실행한다 — 예전엔 이 세 단계를
     * 애플리케이션 레벨에서 나눠 실행해서(GET → LRANGE/LSET → LRANGE/LSET → SET) 그 사이에 같은
     * 토큰이 동시에 재등록되는 경쟁 조건이 이론상 가능했는데, Lua 스크립트로 묶어 그 틈을 없앴다.</p>
     */
    @Override
    public FcmAttachResult attachFcmToken(Long memberId, String refreshToken, String fcmToken, FcmPlatform platform){
        Long code = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.attachFcmToken, Long.class),
                List.of(fcmOwnerKey(fcmToken), sessionKey(memberId)),
                fcmToken, platform.name(), refreshToken, String.valueOf(memberId),
                String.valueOf(LOGIN_SESSION_TTL_SECONDS), userRefreshTokenKey);
        long bitmask = code != null ? code : 0L;
        boolean sessionFound = (bitmask & 1) != 0;
        boolean ownershipTransferred = (bitmask & 2) != 0;
        return new FcmAttachResult(sessionFound, ownershipTransferred);
    }

    /**
     * FCM 발송이 무효/미등록 토큰이라고 보고한 경우, 그 토큰을 현재 갖고 있는 세션에서 떼어낸다.
     * "현재 소유자 조회 + 그 세션에서 떼어내기 + 역인덱스 삭제"를 {@link RedisLuaScript#detachFcmToken}
     * 하나로 원자적으로 실행한다(attachFcmToken과 동일한 이유).
     */
    @Override
    public void detachFcmToken(String fcmToken){
        stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.detachFcmToken, Long.class),
                List.of(fcmOwnerKey(fcmToken)),
                fcmToken, userRefreshTokenKey);
    }

    /**
     * 이 fcm 토큰이 지금 어떤 로그인 세션에 등록되어(귀속되어) 있는지 확인한다 — 역인덱스
     * (`fcm-token-owner-{token}`) 존재 여부가 곧 "유효한가"의 정의다. 클라이언트가 들고 있는 토큰이
     * 서버 기준으로도 여전히 유효한지 확인하는 용도({@code GET /api/fcm/token/valid}).
     */
    @Override
    public boolean isFcmTokenValid(String fcmToken){
        return Boolean.TRUE.equals(stringRedisTemplate.hasKey(fcmOwnerKey(fcmToken)));
    }

    /**
     * 메시지 발송 대상 조회(bulk) — {@code FcmService.sendTicketNotificationsFromMq}가 회원별로
     * 개별 LRANGE를 반복 호출하지 않도록, 파이프라인으로 한 번의 라운드트립에 모든 회원의 세션
     * 리스트를 가져온 뒤 회원별로 "살아있고 fcm 토큰이 등록된 세션"만 걸러 돌려준다. 만료 세션
     * 정리(LREM)는 파이프라인 밖에서(회원별로) 이어서 처리한다 — 정리 대상(죽은 세션)은 흔치
     * 않아서 그 정도 개별 호출은 파이프라이닝의 이득을 해치지 않고, 조회 자체(LRANGE)만 한 번의
     * 라운드트립으로 묶는 것이 핵심이다.
     */
    @Override
    public Map<Long, List<SessionEntry>> getFcmSendTargets(List<Long> memberIds){
        if (memberIds.isEmpty()) {
            return Map.of();
        }
        List<Object> rawResults = stringRedisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            StringRedisConnection stringConnection = (StringRedisConnection) connection;
            memberIds.forEach(memberId -> stringConnection.lRange(sessionKey(memberId), 0, -1));
            return null;
        });

        Map<Long, List<SessionEntry>> result = new HashMap<>();
        for (int i = 0; i < memberIds.size(); i++) {
            Long memberId = memberIds.get(i);
            @SuppressWarnings("unchecked")
            List<String> raw = (List<String>) rawResults.get(i);
            List<SessionEntry> targets = purgeExpiredSessions(memberId, raw).stream()
                    .filter(entry -> entry.fcmToken() != null)
                    .toList();
            if (!targets.isEmpty()) {
                result.put(memberId, targets);
            }
        }
        return result;
    }

    /** 역인덱스가 여전히 이 memberId를 가리킬 때만 지운다 — 이미 다른 소유자로 갱신된 뒤라면 건드리지 않는다. */
    private void clearOwnerIndexIfOwnedBy(String fcmToken, Long memberId){
        Long ownerId = parseMemberId(stringRedisTemplate.opsForValue().get(fcmOwnerKey(fcmToken)));
        if (memberId.equals(ownerId)) {
            stringRedisTemplate.delete(fcmOwnerKey(fcmToken));
        }
    }

    /**
     * 회원의 세션 리스트를 훑어 이미 JWT 만료된 refresh 토큰을 {@code LREM}으로 지우고, 그 시점에
     * 살아있는(만료되지 않은) 세션만 반환한다. Redis 리스트 키 자체의 TTL({@link #LOGIN_SESSION_TTL_SECONDS})은
     * 로그인마다 갱신되는데(§11), 다른 기기가 나중에 로그인하면 그 갱신 때문에 리스트가 개별 refresh
     * 토큰의 30일 수명보다 더 오래 살아남을 수 있다 — 그 사이에 낀 만료 토큰을 그대로 두면 최대 기기 수
     * 제한이 "죽은 세션"까지 카운트해버리므로, 조회/로그인 시점마다 이렇게 걸러낸다. 세션이 최대
     * {@link #MAX_LOGIN_SESSIONS}개뿐이라 매번 전체를 스캔해도 비용은 무시할 만하다.
     */
    private List<SessionEntry> purgeExpiredSessions(Long memberId){
        String key = sessionKey(memberId);
        List<String> raw = redisTemplate.opsForList().range(key, 0, -1);
        return purgeExpiredSessions(memberId, raw);
    }

    /**
     * 위 {@link #purgeExpiredSessions(Long)}와 같은 정리 로직이되, 세션 리스트(raw)를 이미 다른
     * 경로(예: {@link #getFcmSendTargets(List)}의 파이프라인 LRANGE)로 읽어온 경우를 위해 그 결과를
     * 그대로 받아 재사용한다 — 같은 리스트를 다시 LRANGE로 읽는 중복 호출을 피하기 위함이다.
     */
    private List<SessionEntry> purgeExpiredSessions(Long memberId, List<String> raw){
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        String key = sessionKey(memberId);
        List<SessionEntry> active = new ArrayList<>(raw.size());
        for (String json : raw) {
            SessionEntry entry = deserialize(json);
            if (entry == null || isDeadSession(entry.refreshToken())) {
                redisTemplate.opsForList().remove(key, 0, json);
                // 죽은 세션에 붙어 있던 fcm 토큰의 역인덱스도 함께 정리한다 — 남겨두면 /api/fcm/token/valid가
                // 세션이 없는데도 true를 돌려준다. 이미 다른 소유자로 넘어간 뒤라면 건드리지 않는다.
                if (entry != null && entry.fcmToken() != null) {
                    clearOwnerIndexIfOwnedBy(entry.fcmToken(), memberId);
                }
            } else {
                active.add(entry);
            }
        }
        return active;
    }

    /**
     * {@code jwtUtility.isExpire}는 시간 만료(ExpiredJwtException)만 관대하게 처리하고 그 외 파싱
     * 실패(서명 불일치·형식 오류 등)는 그대로 던진다 — 정상적으로는 이 리스트에 우리가 직접 발급한
     * refresh 토큰만 들어가므로 발생하지 않아야 하지만, 서명 키 로테이션 등 예외 상황에서까지 이
     * 청소 로직이 500을 유발하지 않도록 방어적으로 "파싱 자체가 안 되면 만료로 간주해 정리"한다.
     */
    private boolean isDeadSession(String session){
        try {
            return jwtUtility.isExpire(session);
        } catch (Exception e) {
            return true;
        }
    }

    private String sessionKey(Long memberId){
        return userRefreshTokenKey + memberId;
    }

    private String fcmOwnerKey(String fcmToken){
        return fcmTokenOwnerKey + fcmToken;
    }

    private String serialize(SessionEntry entry){
        try {
            return objectMapper.writeValueAsString(entry);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("세션 정보를 직렬화하지 못했습니다", e);
        }
    }

    /** 손상된 값(수동 조작, 스키마 변경 등)은 예외 대신 null로 처리해 호출부가 죽은 세션처럼 정리하게 한다. */
    private SessionEntry deserialize(String json){
        try {
            return objectMapper.readValue(json, SessionEntry.class);
        } catch (Exception e) {
            return null;
        }
    }

    private Long parseMemberId(String raw){
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override

    public void setRedisUserInfo(Long id,String member){
        String key=memberInfoKey(id);
        Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
        if (ttl != null && ttl > 0) {
            redisTemplate.opsForValue().set(key, member, ttl, TimeUnit.SECONDS);
        } else {
            redisTemplate.opsForValue().set(key, member, MEMBER_INFO_TTL_SECONDS, TimeUnit.SECONDS);
        }
    }

    @Override

    public String getUserInfo(Long id){
        return redisTemplate.opsForValue().get(memberInfoKey(id));
    }

    @Override

    public void createAuthCode(String email,String authCode){
        redisTemplate.opsForValue().set(authCodeKey+email,authCode,300, TimeUnit.SECONDS);
        // 새 코드에는 새 시도 횟수를 준다 — 이전 코드의 실패 횟수가 남아 있으면 지운다.
        redisTemplate.delete(authCodeFailKey+email);
    }

    /**
     * 동결(FROZEN) 계정 해제용 인증코드를 발급한다. 유효한 코드(10분)가 이미 있거나 같은 계정에 1시간 안에
     * {@link #MAX_FROZEN_AUTH_MAIL_PER_HOUR}번 발급했으면 새로 발급하지 않고 false를 돌려준다 — 이때
     * 호출부는 메일을 보내지 않는다. 로그인 시도마다 메일이 나가던 것을 막기 위한 제한이다.
     */
    @Override
    public boolean issueFrozenAuthCode(String email, String authCode) {
        Long issued = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.issueFrozenAuthCode, Long.class),
                List.of(authCodeKey + email, frozenAuthMailCountKey + email, authCodeFailKey + email),
                authCode,
                String.valueOf(FROZEN_AUTH_CODE_TTL_SECONDS),
                String.valueOf(TimeUnit.HOURS.toSeconds(1)),
                String.valueOf(MAX_FROZEN_AUTH_MAIL_PER_HOUR));
        return Long.valueOf(1L).equals(issued);
    }

    // 인증코드 검증 + 삭제 + 인증완료 플래그 세팅을 Lua 스크립트로 원자적 처리
    @Override
    public void checkAuthCodeAndMarkVerified(String email, String authCode){
        checkAuthCodeAndMark(email, authCode, verifiedEmailKey + email);
    }

    // 인증완료 플래그 확인 + 삭제를 Lua 스크립트로 원자적 처리
    @Override
    public Boolean checkAndDeleteEmailVerified(String email) {
        Long ans = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.checkAndDeleteVerifiedEmail, Long.class),
                List.of(verifiedEmailKey + email));
        if (ans != 1) {
            return false;
        }
        return true;
    }

    // 비밀번호 재설정 전용 — 공용 verifiedEmailKey가 아니라 passwordResetVerifiedKey에 플래그를 세운다.
    //
    // 인증 코드는 6자리 숫자라 무제한 시도를 받으면 추측으로 뚫릴 수 있어, 코드 비교·실패 횟수 증가·한도 도달 시
    // 정리를 Lua 하나(checkPasswordResetAuthCode)로 원자적으로 처리한다 — 비교와 카운트를 따로 하면 동시
    // 요청이 한도를 넘겨 추가로 시도할 수 있다. 첫 실패부터 1시간 동안 실패 횟수를 세고, 한도(5회)에 닿으면
    // 인증코드·인증완료 플래그·카운터를 모두 지워 남은 상태가 없게 한다(1시간 제한도 함께 사라진다).
    // 반환값은 PASSWORD_RESET_VERIFIED(성공) / 실패 횟수(1 이상) / PASSWORD_RESET_LOCKED(한도 도달).
    @Override
    public long checkAuthCodeAndMarkPasswordResetVerified(String email, String authCode) {
        Long result = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.checkPasswordResetAuthCode, Long.class),
                List.of(authCodeKey + email, passwordResetVerifiedKey + email, passwordResetFailKey + email),
                authCode,
                String.valueOf(TimeUnit.MINUTES.toSeconds(10)),
                String.valueOf(TimeUnit.HOURS.toSeconds(1)),
                String.valueOf(MAX_PASSWORD_RESET_FAIL_COUNT));
        if (result == null) {
            // 파이프라인/트랜잭션 모드가 아니면 null이 올 수 없다 — 잠금(계정 동결)으로 오해되지 않게 실패로 올린다.
            throw new IllegalStateException("비밀번호 재설정 인증 스크립트 결과가 없습니다");
        }
        return result;
    }

    /**
     * 인증코드를 검증하고 맞으면 {@code verifiedFlagKey}에 인증완료 플래그를 세운다 — 회원가입 인증(/mail/verify)과
     * 동결 해제(/mail/unFrozen)가 쓴다. {@link #MAX_AUTH_CODE_FAIL_COUNT}번 틀리면 코드를 폐기하므로 메일을 다시
     * 요청해야 한다. 비밀번호 재설정은 실패 시 계정을 동결하는 별도 규칙이라 이 경로를 쓰지 않는다
     * ({@link #checkAuthCodeAndMarkPasswordResetVerified}).
     */
    private void checkAuthCodeAndMark(String email, String authCode, String verifiedFlagKey) {
        Long result = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.checkAuthCodeWithAttemptLimit, Long.class),
                List.of(authCodeKey + email, authCodeFailKey + email, verifiedFlagKey),
                authCode, String.valueOf(TimeUnit.MINUTES.toSeconds(10)), String.valueOf(MAX_AUTH_CODE_FAIL_COUNT));
        if (result == null || result == -2L) {
            throw new IllegalArgumentException("인증코드가 만료되었거나 존재하지 않습니다. 인증코드를 다시 요청해주세요.");
        }
        if (result == 0L) {
            throw new IllegalArgumentException("인증코드를 " + MAX_AUTH_CODE_FAIL_COUNT
                    + "회 잘못 입력해 코드가 폐기되었습니다. 인증코드를 다시 요청해주세요.");
        }
        if (result > 0L) {
            throw new IllegalArgumentException("인증코드가 올바르지 않습니다. " + result + "회 남았습니다.");
        }
    }

    // 비밀번호 재설정 전용 — checkAndDeleteEmailVerified와 같은 Lua 스크립트를 재사용하되,
    // passwordResetVerifiedKey만 확인+삭제한다.
    @Override
    public Boolean checkAndDeletePasswordResetVerified(String email) {
        Long ans = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.checkAndDeleteVerifiedEmail, Long.class),
                List.of(passwordResetVerifiedKey + email));
        if (ans != 1) {
            return false;
        }
        return true;
    }

    // ── 본인인증 (identity verification) ──────────────────────────────────────

    private static final String identityVerifyKey = "member-identity-verify-";

    @Override

    public void saveIdentityVerification(Long memberId, String identityVerificationId) {
        stringRedisTemplate.opsForValue().set(
                identityVerifyKey + memberId,
                identityVerificationId,
                10, TimeUnit.MINUTES
        );
    }

    /** 본인인증 키 조회 + 삭제를 원자적으로 처리 (없으면 null) */
    @Override
    public String getAndDeleteIdentityVerification(Long memberId) {
        return stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.getAndDeleteIdentityVerification, String.class),
                List.of(identityVerifyKey + memberId)
        );
    }

    // ── 이메일 찾기 (로그인 없이 identityVerificationId 자체를 키로 사용) ──────────

    private static final String emailFindVerifyKey = "member-email-find-verify-";

    @Override

    public void saveEmailFindVerification(String identityVerificationId) {
        stringRedisTemplate.opsForValue().set(
                emailFindVerifyKey + identityVerificationId,
                "1",
                10, TimeUnit.MINUTES
        );
    }

    /** 이메일 찾기용으로 발급된 identityVerificationId인지 조회 + 삭제를 원자적으로 처리 */
    @Override
    public boolean getAndDeleteEmailFindVerification(String identityVerificationId) {
        String value = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.getAndDeleteIdentityVerification, String.class),
                List.of(emailFindVerifyKey + identityVerificationId)
        );
        return value != null;
    }

    // ── 로그인 실패 횟수 관리 ────────────────────────────────────────────

    private static final String loginFailKey = "member-login-fail-";

    /**
     * 로그인 실패 횟수를 1 증가시키고 현재 횟수를 반환한다.
     * 최초 실패 시 TTL 1시간이 세팅된다(이후 실패로 갱신되지 않아, 첫 실패부터 1시간 안에 5회가 쌓여야 동결된다).
     * 반환값이 0이면 최대 횟수(5회)에 도달한 것으로 계정 잠금 신호이며,
     * Lua 스크립트가 키를 이미 삭제한 상태이다.
     */
    @Override
    public Long incrementLoginFailCount(String email) {
        Long count = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.incrementLoginFail, Long.class),
                List.of(loginFailKey + email),
                String.valueOf(TimeUnit.HOURS.toSeconds(1)),
                String.valueOf(MAX_LOGIN_FAIL_COUNT));
        return count != null ? count : 1L;
    }

    @Override

    public void resetLoginFailCount(String email) {
        stringRedisTemplate.delete(loginFailKey + email);
    }

    // ── 로그인 상태 비밀번호 변경(PATCH /api/member/password) 현재 비밀번호 실패 횟수 ──────────

    private static final String passwordChangeFailKey = "member-password-change-fail-";

    /**
     * 현재 비밀번호 불일치 횟수를 1 올린다. 로그인 실패와 같은 Lua 스크립트를 회원 id 키로 재사용하고, 집계 창도
     * 로그인 실패·비밀번호 재설정 인증과 같은 1시간(첫 실패부터)으로 맞춘다 — 반환값이 0이면 최대 횟수에 도달했고
     * 키는 이미 지워진 상태다.
     */
    @Override
    public Long incrementPasswordChangeFailCount(Long memberId) {
        Long count = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.incrementLoginFail, Long.class),
                List.of(passwordChangeFailKey + memberId),
                String.valueOf(TimeUnit.HOURS.toSeconds(1)),
                String.valueOf(MAX_PASSWORD_CHANGE_FAIL_COUNT));
        return count != null ? count : 1L;
    }

    @Override

    public void resetPasswordChangeFailCount(Long memberId) {
        stringRedisTemplate.delete(passwordChangeFailKey + memberId);
    }

    @Override

    public void evictMemberInfo(Long memberId) {
        redisTemplate.delete(memberInfoKey(memberId));
    }

    /**
     * 회원 정보 캐시 키에 붙는 현재 세대를 읽어 {@code member-info-key-{세대}-{id}} 형태로 키를
     * 조립한다. {@code setRedisUserInfo}/{@code getUserInfo}/{@code evictMemberInfo}/
     * {@code logOutAllDevices}/{@code setLoginUserInfo} 전부 이 메서드 하나로 키를 만든다 — 세대
     * 개념이 이 클래스 밖으로 새지 않는다(ConsentDocumentRedisService는 세대 숫자만 넘기고 키
     * 포맷은 모른다).
     */
    private String memberInfoKey(Long id) {
        return userInfoKey + currentGeneration() + "-" + id;
    }

    /** {@link #generationLocalCache}를 거친다 — 캐시 미스/만료 시에만 {@link #loadGenerationFromDb}가 실행된다. */
    private long currentGeneration() {
        return generationLocalCache.get(GENERATION_LOCAL_CACHE_KEY);
    }

    /** DB의 최신 세대 행(append-only라 가장 큰 id)을 현재 세대로 읽는다. 행이 아직 없으면 0. */
    private long loadGenerationFromDb() {
        return consentCacheGenerationRepository.findTopByOrderByIdDesc()
                .map(ConsentCacheGeneration::getId)
                .orElse(0L);
    }

    /**
     * 약관 문서 교체로 회원 정보 캐시 세대가 바뀔 때 호출한다(task.md 3차 지시 2·3번) —
     * {@code ConsentDocumentRedisService.evictCurrentDocuments}가 위임한다. 전환 직전까지의
     * 현재 세대({@link #currentGeneration()})를 "직전 세대"로 간주하고, {@link #generationLocalCache}를
     * {@code newGeneration}으로 즉시 교체한 뒤, 직전 세대의 캐시 키만
     * {@link #evictKeysByPattern}(SCAN+pipeline UNLINK)으로 지운다.
     *
     * <p>세대 전환 이후의 모든 쓰기는 {@link #memberInfoKey}가 이미 새 세대로 키를 만들기 때문에,
     * 지우는 대상(직전 세대)에는 더 이상 아무도 쓰지 않는다 — {@link #evictKeysByPattern}의 SCAN
     * 순회 중 "방금 채워진 캐시가 뒤늦게 지워지는" 경쟁 조건이 세대 전환 전후의 짧은 구간으로만
     * 좁아지고, 그 대상도 전체 회원이 아니라 직전 세대에 실제로 캐시가 있던 회원으로 줄어든다(예전엔
     * {@code member-info-key-*} 전체가 대상이었다 — 아래 {@link #evictKeysByPattern} 트레이드오프
     * 참고).</p>
     *
     * <p>세대 상태는 DB(source of truth) + 이 로컬 캐시 하나뿐이다 — 인스턴스가 하나뿐이라 다른
     * 프로세스와 공유할 Redis 포인터가 필요 없다.</p>
     */
    @Override
    public void rotateMemberInfoGeneration(Long newGeneration) {
        long oldGeneration = currentGeneration();
        generationLocalCache.put(GENERATION_LOCAL_CACHE_KEY, newGeneration);
        evictKeysByPattern(userInfoKey + oldGeneration + "-*");
    }

    /**
     * 주어진 키 패턴에 매칭되는 키를 전부 지운다. {@link #rotateMemberInfoGeneration}이 직전 세대의
     * {@code member-info-key-{세대}-*} 패턴으로 그 세대의 회원 정보 캐시를 지울 때 쓴다.
     *
     * <p>예전엔 SCAN 커서 순회와 UNLINK를 {@code RedisLuaScript.evictConsentAndMemberCache} 하나
     * 안에서 원자적으로 처리했다(task.md 1~4번 지시사항). 그걸 이렇게 바꿨다:
     * <pre>
     * SCAN(cursor 기반, 애플리케이션 레벨에서 반복 호출) ──▶ 애플리케이션 버퍼에 키 적재
     *        ▲                                                  │
     *        │                              버퍼가 {@link #SCAN_BATCH_SIZE}만큼 차면
     *        │                                                  ▼
     *        └───────────  {@link #flushUnlink} — SCAN과는 별개의 커넥션으로 버퍼 전체를
     *                       한 번에(batch) UNLINK 명령 하나로 지움
     * </pre>
     * 종료 조건은 기존 Lua 방식과 동일하게 SCAN이 더 돌려줄 키가 없는 시점(커서가 처음 위치로
     * 돌아옴, {@link Cursor#hasNext()}가 false)이다. 루프가 끝난 뒤 버퍼에 {@link #SCAN_BATCH_SIZE}
     * 미만으로 남아 있는 나머지도 한 번 더 flush한다. flush는 SCAN 커서가 물고 있는 커넥션을 그대로
     * 쓰지 않고 {@link #flushUnlink}가 매번 새 커넥션을 빌려 쓰고 바로 반납한다 — SCAN 왕복과 UNLINK
     * 발행이 서로 다른 커넥션을 타야 한 쪽이 다른 쪽의 커넥션 점유 상태(예: 커서가 열려 있는 도중)에
     * 영향받지 않는다. {@link #SCAN_BATCH_SIZE}가 그리 크지 않아(500) 버퍼당 UNLINK 명령 하나로
     * 묶어도 커맨드 하나가 지나치게 커지지 않는다.</p>
     *
     * <p><b>트레이드오프:</b> 예전엔 SCAN 순회와 UNLINK 발행이 Lua 스크립트 하나(=Redis 입장에서
     * 하나의 명령)로 묶여 있어 그 전체가 원자적이었다. 지금은 여러 SCAN 왕복과 여러 번의 배치 UNLINK로
     * 나뉘어 있어, 순회 도중 어떤 키가 캐시에 새로 적재되는 시점과 겹치면(예: 이 회원 캐시가 이미
     * SCAN에 잡힌 뒤 아직 그 버퍼가 flush되기 전에, 다른 요청이 그 회원 캐시를 다시 채워 넣는 경우)
     * 그 새 값이 뒤늦게 지워질 수 있다. SCAN 자체가 원래 실행 시점 스냅샷을 보장하는 명령이 아니어서
     * 원자적 Lua 방식에서도 없던 보장은 아니지만, 순회 전체가 더 이상 한 명령이 아니게 되며 그 창구가
     * 넓어진다는 점은 알아두되(task.md 6번), 별도 조치 없이 그대로 감수한다 — TTL이 있는 캐시라
     * 최악의 경우에도 다음 TTL 만료 전까지 정합성이 어긋나는 정도로 그친다. {@link #rotateMemberInfoGeneration}
     * 도입 이후로는 이 창구가 "직전 세대 키에, 세대 전환 시점 부근에만" 한정된다 — 세대 전환 후의
     * 쓰기는 이미 새 세대 키를 쓰므로 직전 세대 키를 다시 채우는 쓰기 자체가 없다.</p>
     */
    @Override
    public void evictKeysByPattern(String pattern) {
        List<byte[]> buffer = new ArrayList<>(SCAN_BATCH_SIZE);
        redisTemplate.execute((RedisCallback<Void>) connection -> {
            try (Cursor<byte[]> cursor = connection.scan(
                    ScanOptions.scanOptions().match(pattern).count(SCAN_BATCH_SIZE).build())) {
                while (cursor.hasNext()) {
                    buffer.add(cursor.next());
                    if (buffer.size() >= SCAN_BATCH_SIZE) {
                        flushUnlink(buffer);
                    }
                }
            }
            return null;
        });
        flushUnlink(buffer);
    }

    /**
     * 버퍼에 쌓인 키 전체를 UNLINK 명령 하나로 한 번에 지운다. {@code redisTemplate.execute}가
     * SCAN 커서와는 별개의 커넥션을 새로 빌려 쓰고, 콜백이 끝나면(성공하든 예외가 나든) 그 커넥션을
     * finally에서 반납한다 — SCAN 순회용 커넥션을 물고 있는 채로 이 메서드를 호출해도 서로 다른
     * 커넥션이라 영향을 주고받지 않는다.
     */
    private void flushUnlink(List<byte[]> buffer) {
        if (buffer.isEmpty()) {
            return;
        }
        byte[][] keys = buffer.toArray(new byte[0][]);
        try{
            redisTemplate.execute((RedisCallback<Long>) connection -> connection.unlink(keys));
        }
        finally{
            buffer.clear();
        }
    }
}

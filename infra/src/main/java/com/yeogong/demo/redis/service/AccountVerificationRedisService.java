package com.yeogong.demo.redis.service;

import com.yeogong.demo.member.business.port.AccountVerificationStore;
import com.yeogong.demo.redis.RedisLuaScript;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.business.dto.PendingAccountVerification;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * 계좌 인증(business-auth, KG이니시스 acctchk) 대기 세션 관리.
 *
 * <p>{@code TicketOrderCacheService}의 {@code order:purchase:{paymentId}} 패턴을 그대로 모방한다 —
 * STEP1 요청 시점에 서버가 mTxid를 생성해 원래 요청 내용(계좌번호/은행코드/파트너명 등)을
 * 이 키로 저장해두고, STEP2 콜백이 도착하면 원자적 GET+DEL로 소비한다. 토큰이 없으면(만료 또는 중복
 * 콜백) 세션 만료로 간주해 즉시 차단한다.</p>
 *
 * <p>TTL은 10분이다 — 이니시스 STEP3 요청은 STEP2 이후 5분 이내여야 한다는 제약이 있지만, 그건
 * "우리 서버가 콜백을 받은 뒤 STEP3을 호출하기까지"의 제약이라 이 세션의 TTL과는 별개다. 이 TTL은
 * "사용자가 STEP1 팝업을 띄운 뒤 인증을 끝마치기까지" 걸리는 시간을 커버해야 하므로, 구매 세션 토큰과
 * 동일하게 10분을 준다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccountVerificationRedisService implements AccountVerificationStore {

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    private static final String KEY_PREFIX = "businessAuth:accountVerify:";
    static final long SESSION_TTL_MINUTES = 10L;

    /** STEP1 요청 시점에 대기 세션을 저장한다. TTL(10분) 내에 콜백이 오지 않으면 자동 만료된다. */
    @Override
    public void save(String mTxid, PendingAccountVerification pending) {
        try {
            String json = objectMapper.writeValueAsString(pending);
            stringRedisTemplate.opsForValue().set(
                    KEY_PREFIX + mTxid, json, SESSION_TTL_MINUTES, TimeUnit.MINUTES);
            log.debug("계좌 인증 대기 세션 저장 — mTxid={}, memberId={}, ttl={}min",
                    mTxid, pending.memberId(), SESSION_TTL_MINUTES);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("계좌 인증 대기 세션 직렬화에 실패했습니다. mTxid=" + mTxid, e);
        }
    }

    /**
     * 대기 세션을 원자적으로 조회하고 삭제한다(GET + DEL Lua) — 콜백(success/fail) 어느 쪽이든 최초 1회만
     * 소비할 수 있다.
     *
     * @return 세션이 존재하면 그 내용, 없으면(만료 또는 중복 콜백) 빈 Optional
     */
    @Override
    public Optional<PendingAccountVerification> getAndDelete(String mTxid) {
        String json = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.getAndDeleteAccountVerificationSession, String.class),
                List.of(KEY_PREFIX + mTxid)
        );
        if (json == null) {
            log.debug("계좌 인증 대기 세션 없음(만료 또는 중복 콜백) — mTxid={}", mTxid);
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, PendingAccountVerification.class));
        } catch (JsonProcessingException e) {
            log.error("계좌 인증 대기 세션 역직렬화 실패 — mTxid={}", mTxid, e);
            return Optional.empty();
        }
    }
}

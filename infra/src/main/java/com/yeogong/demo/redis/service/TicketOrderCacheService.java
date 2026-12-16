package com.yeogong.demo.redis.service;

import com.yeogong.demo.ticket.port.TicketOrderCache;
import com.yeogong.demo.redis.RedisLuaScript;

import com.yeogong.demo.payment.dto.CancelAmountPreview;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * 티켓 구매/취소 세션 데이터 관리.
 *
 * <p>구매 성공 시 {@code order:purchase:{paymentId}} 키를 10분 TTL로 저장하고,
 * 결제 확인(confirm) 시 원자적 GET+DEL로 토큰을 소비한다.
 * 토큰이 없으면 세션 만료 또는 중복 confirm으로 간주해 즉시 차단한다.
 * 키 기준은 orderId(auto-increment PK, 예측 가능)가 아니라 사용자에게 노출되는 paymentId(불투명 UUID)다.</p>
 *
 * <p>결제 확인 플로우와 대칭으로, 취소 진행 플로우도 취소 예상 금액 조회(GET) 시점에
 * {@code order:cancel:{paymentId}} 키로 예상 취소 데이터를 캐싱해두고, 실제 취소 처리 시점에 같은
 * GET+DEL 패턴으로 소비한다 — 취소 처리 시점에 금액을 다시 계산하지 않고 조회 시점 값을 그대로
 * 반영하기 위함이다. 소비자가 직접 취소를 요청하는 경로에서만 쓴다. 캐싱된 값에는 조회한 회원
 * id도 함께 담겨, 실제 취소 요청을 보낸 회원과 일치하는지 Redis 값 자체로 재확인할 수 있다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TicketOrderCacheService implements TicketOrderCache {

    private final StringRedisTemplate stringRedisTemplate;

    private static final String PURCHASE_TOKEN_PREFIX = "order:purchase:";
    static final long PURCHASE_TOKEN_TTL_MINUTES = 10L;

    private static final String CANCEL_PREVIEW_PREFIX = "order:cancel:";

    private static final String CANCEL_PREVIEW_DELIMITER = ":";
    /** {@code paymentMethod}/{@code cancelableUntil}가 null일 때 쓰는 자리표시자 — 실제 결제수단
     *  라벨이나 {@link LocalDateTime#toString()} 결과와 절대 겹치지 않는 값이라 구분에 안전하다. */
    private static final String CANCEL_PREVIEW_NULL_MARKER = "NULL";

    /**
     * 구매 성공 후 결제 세션 토큰을 저장한다.
     * TTL(10분) 내에 confirm이 오지 않으면 자동 만료된다.
     */
    @Override
    public void setPurchaseToken(String paymentId) {
        stringRedisTemplate.opsForValue().set(
                PURCHASE_TOKEN_PREFIX + paymentId,
                "1",
                PURCHASE_TOKEN_TTL_MINUTES,
                TimeUnit.MINUTES
        );
        log.debug("구매 토큰 저장 — paymentId={}, ttl={}min", paymentId, PURCHASE_TOKEN_TTL_MINUTES);
    }

    /**
     * 토큰을 원자적으로 조회하고 삭제한다 (GET + DEL Lua).
     *
     * @return 토큰이 존재하면 true(소비 완료), 없으면 false(만료 또는 중복 요청)
     */
    @Override
    public boolean checkAndDeletePurchaseToken(String paymentId) {
        String value = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.getAndDeletePurchaseToken, String.class),
                List.of(PURCHASE_TOKEN_PREFIX + paymentId)
        );
        boolean exists = value != null;
        log.debug("구매 토큰 체크 — paymentId={}, exists={}", paymentId, exists);
        return exists;
    }

    /**
     * 취소 예상 금액 조회(GET) 결과를 캐싱한다. TTL(10분) 내에 실제 취소 요청이 오지 않으면
     * 자동 만료되며, 이 경우 실제 취소 시점에는 다시 조회부터 해야 한다.
     *
     * <p>소비(GET+DEL) 전에 같은 paymentId로 다시 호출되면(사용자가 취소 화면을 새로고침하는 등) 이전
     * 캐시 값을 덮어써 최신 계산값으로 갱신한다 — Redis {@code SET}은 조건부(NX/XX)가
     * 아닌 무조건 덮어쓰기라, {@code previewCancelAmount}가 매번 {@code calculateExpectedCancelAmount}로
     * 새로 계산한 값을 그대로 여기 넘기기만 하면 자연히 이 동작이 보장된다 — 별도의 "존재하면 덮어쓰지
     * 않는다" 같은 조건부 로직을 추가할 필요가 없다. TTL도 매 호출마다 10분으로 다시 시작된다.</p>
     */
    @Override
    public void setCancelPreview(String paymentId, CancelAmountPreview preview) {
        String paymentMethod = preview.paymentMethod() != null ? preview.paymentMethod() : CANCEL_PREVIEW_NULL_MARKER;
        String cancelableUntil = preview.cancelableUntil() != null
                ? preview.cancelableUntil().toString() : CANCEL_PREVIEW_NULL_MARKER;
        stringRedisTemplate.opsForValue().set(
                CANCEL_PREVIEW_PREFIX + paymentId,
                preview.expectedRefundAmount() + CANCEL_PREVIEW_DELIMITER + preview.currentCancelableAmount()
                        + CANCEL_PREVIEW_DELIMITER + preview.memberId()
                        + CANCEL_PREVIEW_DELIMITER + paymentMethod
                        + CANCEL_PREVIEW_DELIMITER + cancelableUntil,
                CANCEL_PREVIEW_TTL_MINUTES,
                TimeUnit.MINUTES
        );
        log.debug("취소 예상 금액 캐싱(기존 값이 있으면 덮어씀) — paymentId={}, preview={}, ttl={}min",
                paymentId, preview, CANCEL_PREVIEW_TTL_MINUTES);
    }

    /**
     * 캐싱된 취소 예상 금액을 원자적으로 조회하고 삭제한다 (GET + DEL Lua) — 1회성 소비.
     *
     * <p>반환된 {@link CancelAmountPreview#memberId()}는 호출부(취소 처리 API)가 지금 요청을 보낸
     * 인증된 회원과 일치하는지 반드시 검증해야 한다 — 이 메서드 자체는 값을 그대로
     * 돌려줄 뿐 회원 일치 여부를 검증하지 않는다.</p>
     *
     * @return 캐싱된 값이 있으면 그 값(소비 완료), 없으면(미조회 또는 TTL 만료) empty
     */
    @Override
    public Optional<CancelAmountPreview> getAndDeleteCancelPreview(String paymentId) {
        String value = stringRedisTemplate.execute(
                new DefaultRedisScript<>(RedisLuaScript.getAndDeleteCancelPreview, String.class),
                List.of(CANCEL_PREVIEW_PREFIX + paymentId)
        );
        log.debug("취소 예상 금액 캐시 소비 — paymentId={}, found={}", paymentId, value != null);
        if (value == null) {
            return Optional.empty();
        }
        // limit=5 — cancelableUntil(LocalDateTime#toString())이 "HH:mm:ss"처럼 구분자(:)를 자체적으로
        // 포함하므로, 마지막 필드는 남은 문자열 전체를 그대로 가져가야 한다. parts.length가 3/4로 짧을
        // 수 있는 경우(이 필드들이 추가되기 전에 캐싱된 값 — TTL 10분이라 배포 직후 잠깐만 존재)도
        // 방어적으로 처리한다.
        String[] parts = value.split(CANCEL_PREVIEW_DELIMITER, 5);
        String paymentMethod = (parts.length > 3 && !CANCEL_PREVIEW_NULL_MARKER.equals(parts[3])) ? parts[3] : null;
        LocalDateTime cancelableUntil = (parts.length > 4 && !CANCEL_PREVIEW_NULL_MARKER.equals(parts[4]))
                ? LocalDateTime.parse(parts[4]) : null;
        return Optional.of(new CancelAmountPreview(
                Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]),
                paymentMethod, cancelableUntil));
    }
}

package com.yeogong.demo.redis;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.redis.service.TicketOrderCacheService;
import com.yeogong.demo.payment.dto.CancelAmountPreview;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 Redis(localhost:6379) 연결 기반 통합 테스트 — {@link TicketOrderCacheService}.
 *
 * <p>GET+DEL(원자적 소비)·TTL·"재조회 시 덮어쓰기(SET)" 같은 동작은 StringRedisTemplate을 mock으로
 * 바꿔서는 의미 있게 검증할 수 없다(test-writing 스킬 — Redis 관여 코드는 항상 실제 Redis).</p>
 *
 * <ul>
 *   <li>KopisScheduler                : @PostConstruct 배치 실행 방지용 MockBean</li>
 *   <li>AdvancePerformanceRepository  : Redis 동작만 검증하기 위한 MockBean(다른 Redis 통합 테스트와
 *       동일한 컨벤션)</li>
 *   <li>OverseaAdvanceRepository      : 위와 동일한 이유로 MockBean</li>
 * </ul>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
class TicketOrderCacheServiceTest {

    private static final String PURCHASE_TOKEN_PREFIX = "order:purchase:";
    private static final String CANCEL_PREVIEW_PREFIX = "order:cancel:";

    private static final String PAYMENT_ID = "test-payment-id-ticket-order-cache";

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private TicketOrderCacheService ticketOrderCacheService;
    @Autowired private StringRedisTemplate redisTemplate;

    @AfterEach
    void cleanup() {
        redisTemplate.delete(PURCHASE_TOKEN_PREFIX + PAYMENT_ID);
        redisTemplate.delete(CANCEL_PREVIEW_PREFIX + PAYMENT_ID);
    }

    // ════════════════════════════════════════════════════════════════════
    //  구매 세션 토큰 — setPurchaseToken / checkAndDeletePurchaseToken
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("구매 세션 토큰 — GET+DEL 1회성 소비")
    class PurchaseTokenTests {

        @Test
        @DisplayName("저장한 토큰을 한 번은 소비할 수 있다")
        void setThenConsume_succeedsOnce() {
            ticketOrderCacheService.setPurchaseToken(PAYMENT_ID);

            assertThat(ticketOrderCacheService.checkAndDeletePurchaseToken(PAYMENT_ID)).isTrue();
        }

        @Test
        @DisplayName("한 번 소비하면 같은 토큰을 다시 소비할 수 없다")
        void consumedToken_cannotBeConsumedAgain() {
            ticketOrderCacheService.setPurchaseToken(PAYMENT_ID);
            ticketOrderCacheService.checkAndDeletePurchaseToken(PAYMENT_ID);

            assertThat(ticketOrderCacheService.checkAndDeletePurchaseToken(PAYMENT_ID)).isFalse();
        }

        @Test
        @DisplayName("저장한 적 없는 토큰은 소비할 수 없다")
        void neverSetToken_cannotBeConsumed() {
            assertThat(ticketOrderCacheService.checkAndDeletePurchaseToken(PAYMENT_ID)).isFalse();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  취소 예상 금액 캐시 — setCancelPreview / getAndDeleteCancelPreview
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("취소 예상 금액 캐시 — round-trip + GET+DEL 1회성 소비")
    class CancelPreviewRoundTripTests {

        @Test
        @DisplayName("저장한 값을 그대로 조회(소비)할 수 있다")
        void setThenConsume_returnsSameValue() {
            CancelAmountPreview preview = new CancelAmountPreview(45_000L, 50_000L, 99L, null, null);

            ticketOrderCacheService.setCancelPreview(PAYMENT_ID, preview);
            Optional<CancelAmountPreview> result = ticketOrderCacheService.getAndDeleteCancelPreview(PAYMENT_ID);

            assertThat(result).contains(preview);
        }

        @Test
        @DisplayName("paymentMethod/cancelableUntil이 있어도(취소 가능 마감시각의 콜론 포함) 그대로 조회된다")
        void setThenConsume_withPaymentMethodAndCancelableUntil_returnsSameValue() {
            // cancelableUntil(LocalDateTime#toString())은 "2026-08-29T10:15:30" 처럼 그 자체로 구분자(:)를
            // 포함한다 — split 시 마지막 필드가 통째로 보존되는지 검증한다.
            CancelAmountPreview preview = new CancelAmountPreview(
                    45_000L, 50_000L, 99L, "카드", LocalDateTime.of(2026, 8, 29, 10, 15, 30));

            ticketOrderCacheService.setCancelPreview(PAYMENT_ID, preview);
            Optional<CancelAmountPreview> result = ticketOrderCacheService.getAndDeleteCancelPreview(PAYMENT_ID);

            assertThat(result).contains(preview);
        }

        @Test
        @DisplayName("한 번 소비하면 같은 캐시를 다시 소비할 수 없다")
        void consumedPreview_cannotBeConsumedAgain() {
            ticketOrderCacheService.setCancelPreview(PAYMENT_ID, new CancelAmountPreview(45_000L, 50_000L, 99L, null, null));
            ticketOrderCacheService.getAndDeleteCancelPreview(PAYMENT_ID);

            assertThat(ticketOrderCacheService.getAndDeleteCancelPreview(PAYMENT_ID)).isEmpty();
        }

        @Test
        @DisplayName("조회한 적 없는(캐싱 안 된) paymentId는 empty를 반환한다")
        void neverCached_returnsEmpty() {
            assertThat(ticketOrderCacheService.getAndDeleteCancelPreview(PAYMENT_ID)).isEmpty();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  소비 전 재조회 시 최신 값으로 갱신 — task.md 8번
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("setCancelPreview — 소비(GET+DEL) 전 재호출 시 기존 값을 덮어써 갱신한다(task.md 8번)")
    class RefreshBeforeConsumeTests {

        @Test
        @DisplayName("같은 paymentId로 두 번 캐싱하면, 소비 시 나중에 저장한(최신) 값이 반환된다")
        void secondSetPreview_overwritesFirst() {
            CancelAmountPreview stalePreview = new CancelAmountPreview(45_000L, 50_000L, 99L, null, null);
            CancelAmountPreview freshPreview = new CancelAmountPreview(40_000L, 50_000L, 99L, null, null);

            // 사용자가 취소 예상 금액 조회 화면을 새로고침해 같은 주문을 다시 조회한 상황을 흉내낸다 —
            // 예: 첫 조회와 재조회 사이에 환불 정책의 날짜 구간이 바뀌어 예상 환불액이 달라진 경우.
            ticketOrderCacheService.setCancelPreview(PAYMENT_ID, stalePreview);
            ticketOrderCacheService.setCancelPreview(PAYMENT_ID, freshPreview);

            Optional<CancelAmountPreview> result = ticketOrderCacheService.getAndDeleteCancelPreview(PAYMENT_ID);

            assertThat(result).contains(freshPreview);
        }

        @Test
        @DisplayName("재호출로 TTL도 새로 시작된다")
        void secondSetPreview_resetsTtl() throws InterruptedException {
            ticketOrderCacheService.setCancelPreview(PAYMENT_ID, new CancelAmountPreview(45_000L, 50_000L, 99L, null, null));
            Thread.sleep(1100);
            Long ttlAfterFirstSet = redisTemplate.getExpire(CANCEL_PREVIEW_PREFIX + PAYMENT_ID, java.util.concurrent.TimeUnit.SECONDS);

            ticketOrderCacheService.setCancelPreview(PAYMENT_ID, new CancelAmountPreview(40_000L, 50_000L, 99L, null, null));
            Long ttlAfterSecondSet = redisTemplate.getExpire(CANCEL_PREVIEW_PREFIX + PAYMENT_ID, java.util.concurrent.TimeUnit.SECONDS);

            assertThat(ttlAfterFirstSet).isNotNull();
            assertThat(ttlAfterSecondSet).isNotNull();
            // 1초 넘게 흐른 뒤 다시 SET했으므로, 갱신된 TTL이 첫 SET 직후 잰 값보다 (거의) 되돌아와 있어야 한다.
            assertThat(ttlAfterSecondSet).isGreaterThan(ttlAfterFirstSet);
        }
    }
}

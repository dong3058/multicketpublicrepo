package com.yeogong.demo.security.filter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.AntPathMatcher;

import java.util.Arrays;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RateLimitPolicy의 method+pathPattern이 실제 요청 경로와 의도한 대로만 매칭되는지 검증.
 *
 * <p>{@link RateLimitFilter#resolvePolicy}와 동일한 매칭 로직(AntPathMatcher, 선언 순서상 첫
 * 매치)을 그대로 재현한다. creator 통계쿼리 3개(대시보드/예매요약/CSV)는 회원·IP별 개별 버킷
 * ({@code global=false})이고, {@code POST /ticket/purchase}(TICKET_PURCHASE)는 전체 유저 합산
 * 전역 버킷({@code global=true})이다 — 다른 /creator/** 경로나 /order/ticket/** 경로는 여전히
 * rate limit 대상이 아니다.</p>
 */
class RateLimitPolicyTest {

    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

    private static Optional<RateLimitPolicy> resolve(String method, String path) {
        return Arrays.stream(RateLimitPolicy.values())
                .filter(p -> p.getMethod() == null || p.getMethod().equalsIgnoreCase(method))
                .filter(p -> PATH_MATCHER.match(p.getPathPattern(), path))
                .findFirst();
    }

    @Test
    @DisplayName("GET /creator/dashboard/5 → CREATOR_DASHBOARD")
    void creatorDashboard_matches() {
        assertThat(resolve("GET", "/api/v1/creator/dashboard/5")).contains(RateLimitPolicy.CREATOR_DASHBOARD);
    }

    @Test
    @DisplayName("POST /creator/dashboard/5 → 매칭 안 됨 (메서드 불일치, GET 전용)")
    void creatorDashboard_wrongMethod_doesNotMatch() {
        assertThat(resolve("POST", "/api/v1/creator/dashboard/5")).isEmpty();
    }

    @Test
    @DisplayName("GET /creator/reservations/5/10 → CREATOR_RESERVATION_SUMMARY")
    void creatorReservationSummary_matches() {
        assertThat(resolve("GET", "/api/v1/creator/reservations/5/10"))
                .contains(RateLimitPolicy.CREATOR_RESERVATION_SUMMARY);
    }

    @Test
    @DisplayName("GET /creator/reservations/export/5/10 → CREATOR_RESERVATIONS_EXPORT_CSV (요약 정책과 안 겹침)")
    void creatorReservationsExportCsv_matches_notConfusedWithSummary() {
        assertThat(resolve("GET", "/api/v1/creator/reservations/export/5/10"))
                .contains(RateLimitPolicy.CREATOR_RESERVATIONS_EXPORT_CSV);
    }

    @Test
    @DisplayName("GET /creator/list/0 → 매칭 안 됨 (통계쿼리 경로가 아니라 rate limit 미적용)")
    void creatorList_doesNotMatch() {
        assertThat(resolve("GET", "/api/v1/creator/list/0")).isEmpty();
    }

    @Test
    @DisplayName("GET /creator/detail/5 → 매칭 안 됨 (통계쿼리 경로가 아니라 rate limit 미적용)")
    void creatorDetail_doesNotMatch() {
        assertThat(resolve("GET", "/api/v1/creator/detail/5")).isEmpty();
    }

    @Test
    @DisplayName("POST /creator → 매칭 안 됨 (공연 등록은 rate limit 미적용)")
    void creatorRegister_doesNotMatch() {
        assertThat(resolve("POST", "/api/v1/creator")).isEmpty();
    }

    @Test
    @DisplayName("PUT /creator/update/5 → 매칭 안 됨 (공연 수정은 rate limit 미적용)")
    void creatorUpdate_doesNotMatch() {
        assertThat(resolve("PUT", "/api/v1/creator/update/5")).isEmpty();
    }

    @Test
    @DisplayName("POST /ticket/purchase → TICKET_PURCHASE (전역 버킷)")
    void ticketPurchase_matchesGlobalPolicy() {
        assertThat(resolve("POST", "/api/v1/ticket/purchase")).contains(RateLimitPolicy.TICKET_PURCHASE);
    }

    @Test
    @DisplayName("POST /api/v3/ticket/purchase → v1과 같은 TICKET_PURCHASE (전역 버킷을 함께 쓴다)")
    void ticketPurchaseV3_sharesGlobalPolicyWithV1() {
        assertThat(resolve("POST", "/api/v3/ticket/purchase")).contains(RateLimitPolicy.TICKET_PURCHASE);
    }

    @Test
    @DisplayName("GET /ticket/purchase → 매칭 안 됨 (TICKET_PURCHASE는 POST 전용)")
    void ticketPurchase_wrongMethod_doesNotMatch() {
        assertThat(resolve("GET", "/api/v1/ticket/purchase")).isEmpty();
    }

    @Test
    @DisplayName("TICKET_PURCHASE는 global=true, creator 통계쿼리 3개는 global=false")
    void globalFlag_distinguishesTicketPurchaseFromCreatorPolicies() {
        assertThat(RateLimitPolicy.TICKET_PURCHASE.isGlobal()).isTrue();
        assertThat(RateLimitPolicy.CREATOR_DASHBOARD.isGlobal()).isFalse();
        assertThat(RateLimitPolicy.CREATOR_RESERVATION_SUMMARY.isGlobal()).isFalse();
        assertThat(RateLimitPolicy.CREATOR_RESERVATIONS_EXPORT_CSV.isGlobal()).isFalse();
    }
}

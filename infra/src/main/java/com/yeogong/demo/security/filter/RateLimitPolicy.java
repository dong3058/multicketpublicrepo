package com.yeogong.demo.security.filter;

import lombok.Getter;

/**
 * {@link RateLimitFilter}가 참조하는 경로별 제한 정책.
 *
 * <p>{@code method}가 null이면 메서드 무관하게 매칭한다. {@code pathPattern}은
 * {@link org.springframework.util.AntPathMatcher} 문법(예: "/creator/**")을 따른다.
 * 여러 정책이 매칭되면 선언 순서상 첫 번째 것을 사용한다 — 구체적인 경로를 위에 둘 것.</p>
 */
@Getter
public enum RateLimitPolicy {


    //capacity--> 용량, refillperioidseconds 용량을 해당 시간동안 균등하게 나눠서 ㅐ채움
    //즉 3,5면  1개를 1.67초에 한개씩 채운다 이런의미.

    // creator 통계쿼리 경로(대시보드/예매 요약/CSV 내보내기) — 무거운 집계 쿼리라 완만하게 제한.
    CREATOR_RESERVATIONS_EXPORT_CSV("GET", "/api/v1/creator/reservations/export/*/*", 10, 60, false),
    CREATOR_RESERVATION_SUMMARY("GET", "/api/v1/creator/reservations/*/*", 10, 60, false),
    CREATOR_DASHBOARD("GET", "/api/v1/creator/dashboard/*", 10, 60, false),
    // v2(#154, api-versioning 스킬 참고) 대시보드도 같은 제한.
    CREATOR_DASHBOARD_V2("GET", "/api/v2/creator/dashboard/*", 10, 60, false),

    // 티켓 구매 — 회원별이 아니라 전체 유저 합산 트래픽을 제한한다(global=true). 티켓 오픈 시점의
    // 동시 몰림을 서버 전체 단위로 완만하게 흘려보내는 역할로, 기존에 TicketPurchaseService가 쓰던
    // 회차 단위 분산락(Redisson)을 대체한다. v1·v3 구매가 버킷 하나를 같이 쓰도록 버전 세그먼트를 와일드카드로 둔다
    // (정책을 나누면 버킷도 나뉘어 전체 허용량이 두 배가 된다).
    TICKET_PURCHASE("POST", "/api/v*/ticket/purchase", 100, 1, true);

    private final String method;
    private final String pathPattern;
    private final long capacity;
    private final long refillPeriodSeconds;
    private final boolean global;

    RateLimitPolicy(String method, String pathPattern, long capacity, long refillPeriodSeconds, boolean global) {
        this.method = method;
        this.pathPattern = pathPattern;
        this.capacity = capacity;
        this.refillPeriodSeconds = refillPeriodSeconds;
        this.global = global;
    }
}

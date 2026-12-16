package com.yeogong.demo.creator;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * task.md(추가 지시 2번) — 공연 전체 예매내역 조회(GET /creator/reservations/{performanceId}/list/{cursorId})
 * 전용 정렬 옵션. 정확히 1개만 선택 가능하며, 공연일/예매일 기준 × 방향(가까운·먼, 최신·오래된) 조합 4개에
 * 예매자 이름 오름차순 1개를 더했다.
 */
@Schema(description = "예매내역 정렬 옵션 — 5개 중 1개만 선택")
public enum ReservationHistorySortOption {

    /** 공연일(회차) 가까운순 — enableDate 오름차순. */
    PERFORMANCE_DATE_ASC,

    /** 예매일 최신순 — 주문 생성일 내림차순(orderId는 생성 순서와 비례하므로 orderId 내림차순으로 대체). */
    BOOKING_DATE_DESC,

    /** 예매일 오래된순(기본값) — 주문 생성일 오름차순. */
    BOOKING_DATE_ASC,

    /** 공연일(회차) 먼순 — enableDate 내림차순. */
    PERFORMANCE_DATE_DESC,

    /**
     * 예매자 이름 오름차순(가나다순) — 주문에 기재된 예매자 이름(buyerName)만 기준으로 하고, 이름이 같으면
     * orderId 오름차순. buyerName이 없는 과거 주문은 맨 뒤.
     */
    BUYER_NAME_ASC
}

package com.yeogong.demo.payment.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 배치 파티셔닝용 PENDING 주문의 orderId 최솟값/최댓값 DTO.
 *
 * <p>QueryDSL {@code Projections.constructor}로 직접 매핑된다.</p>
 */
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class OrderBatchIds {
    /** PENDING 주문 중 가장 작은 orderId (대상 없으면 null) */
    private Long minId;
    /** PENDING 주문 중 가장 큰 orderId  (대상 없으면 null) */
    private Long maxId;
}

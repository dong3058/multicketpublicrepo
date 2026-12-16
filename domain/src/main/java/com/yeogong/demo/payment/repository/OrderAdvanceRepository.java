package com.yeogong.demo.payment.repository;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.dto.OrderBatchIds;
import com.yeogong.demo.payment.dto.OrderListDto;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Order 배치 전용 QueryDSL 커스텀 레포지토리 인터페이스.
 */
public interface OrderAdvanceRepository {

    /**
     * 배치 실행 기준 시각({@code cutoff}) 이전에 생성된 PENDING 주문의
     * orderId MIN/MAX 값을 조회한다.
     *
     * <p>대상 주문이 없으면 {@code minId = null, maxId = null}인 {@link OrderBatchIds}를 반환한다.</p>
     *
     * @param cutoff 이 시각보다 이전(create_date &lt; cutoff)에 생성된 PENDING 주문이 대상
     * @return orderId의 min/max 값을 담은 DTO
     */
    OrderBatchIds getMinMax(LocalDateTime cutoff);

    /**
     * paymentId(= Order.paymentKey)와 소유 회원으로 주문 단건을 조회한다.
     * 본인 소유가 아니거나 존재하지 않으면 빈 Optional을 반환한다.
     */
    Optional<OrderListDto> getOrderByPaymentId(Member member, String paymentId);
}

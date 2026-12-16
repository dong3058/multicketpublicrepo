package com.yeogong.demo.payment.batch;

import com.yeogong.demo.payment.pending.PendingOrderCancellationService;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.item.ItemProcessor;

/**
 * PENDING 주문 ID(Long)를 받아 만료 처리(결제 실패 확정 + 재고 복원)를 수행하는 Processor.
 *
 * <p>실제 처리 로직(PENDING 재확인, PortOne 취소 시도, 예외별 분기, 락 선점)은
 * {@link PendingOrderCancellationService}가 담당한다 — Redis(Redisson) delayed queue 컨슈머(메인
 * 경로)와 이 안전망 배치가 동일한 서비스를 공유 호출한다.</p>
 */
@RequiredArgsConstructor
public class PendingOrderItemProcessor implements ItemProcessor<Long, Long> {

    private final PendingOrderCancellationService pendingOrderCancellationService;

    /**
     * @param orderId Reader가 전달한 주문 PK (Long)
     * @return 처리 완료된 orderId, 스킵 대상은 {@code null}
     */
    @Override
    public Long process(Long orderId) {
        return pendingOrderCancellationService.tryExpirePendingOrder(orderId).orElse(null);
    }
}

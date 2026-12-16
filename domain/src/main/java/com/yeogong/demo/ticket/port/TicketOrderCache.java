package com.yeogong.demo.ticket.port;

import com.yeogong.demo.payment.dto.CancelAmountPreview;
import java.util.Optional;

/**
 * 결제 진입 토큰과 취소 예상 금액을 잠깐 보관하는 캐시(Redis).
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code TicketOrderCacheService}이다.</p>
 */
public interface TicketOrderCache {

    /** 취소 예상 금액 캐시 TTL(분) — 응답 DTO({@code CancelAmountPreviewResponse#validForMinutes})가 그대로 노출한다. */
    long CANCEL_PREVIEW_TTL_MINUTES = 10L;

    void setPurchaseToken(String paymentId);

    boolean checkAndDeletePurchaseToken(String paymentId);

    void setCancelPreview(String paymentId, CancelAmountPreview preview);

    Optional<CancelAmountPreview> getAndDeleteCancelPreview(String paymentId);
}

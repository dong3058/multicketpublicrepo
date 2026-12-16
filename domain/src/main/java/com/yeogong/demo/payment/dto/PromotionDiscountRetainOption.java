package com.yeogong.demo.payment.dto;

/**
 * 결제 취소 시 카드사 프로모션 할인 유지 옵션. PortOne API의 {@code promotionDiscountRetainOption} 값과 1:1 대응한다
 * (RETAIN: 할인 유지, RELEASE: 할인 해제).
 *
 * <p>예전엔 PortOne SDK 타입을 요청 DTO에 그대로 썼는데, 도메인이 SDK를 의존하지 않도록 같은 값을 갖는 도메인
 * enum으로 바꿨다. infra 모듈의 {@code PaymentClientService}가 SDK 타입으로 변환한다.</p>
 */
public enum PromotionDiscountRetainOption {
    RETAIN,
    RELEASE
}

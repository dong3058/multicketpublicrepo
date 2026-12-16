package com.yeogong.demo.payment.batch;

import com.yeogong.demo.config.batch.AbstractIdSkipListener;
import org.springframework.stereotype.Component;

/** PENDING 주문 만료 배치 전용 SkipListener — 스킵된 주문의 orderId를 로그·Sentry에 남긴다. */
@Component
public class PendingOrderSkipListener extends AbstractIdSkipListener<Long, Long> {

    public PendingOrderSkipListener() {
        super("PendingOrderBatch");
    }

    @Override
    protected Object describeReadItem(Long orderId) {
        return "orderId=" + orderId;
    }

    @Override
    protected Object describeWriteItem(Long orderId) {
        return "orderId=" + orderId;
    }
}

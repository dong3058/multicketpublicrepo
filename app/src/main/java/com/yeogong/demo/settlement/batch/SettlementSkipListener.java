package com.yeogong.demo.settlement.batch;

import com.yeogong.demo.config.batch.AbstractIdSkipListener;
import org.springframework.stereotype.Component;


/**
 * 정산 자동 생성 배치 전용 SkipListener.
 *
 * <p>read·write 아이템 모두 회차(ticket_date) id(Long)라 회차 id로 기록한다.</p>
 */
@Component
public class SettlementSkipListener extends AbstractIdSkipListener<Long, Long> {

    public SettlementSkipListener() {
        super("SettlementBatch");
    }

    @Override
    protected Object describeReadItem(Long ticketDateId) {
        return "ticketDateId=" + ticketDateId;
    }

    @Override
    protected Object describeWriteItem(Long ticketDateId) {
        return "ticketDateId=" + ticketDateId;
    }
}

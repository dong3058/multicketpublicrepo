package com.yeogong.demo.outbox.port;

import com.yeogong.demo.outbox.OutboxCdcMessage;

/**
 * 관리자가 실패한 outbox 이벤트를 다시 실행할 때, 저장된 메시지를 원래 소비 로직으로 다시 처리한다.
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code RabbitMqManager}이다.</p>
 */
public interface OutboxEventRetrier {

    void retryOutboxEvent(OutboxCdcMessage message);
}

package com.yeogong.demo.outbox;

import com.yeogong.demo.outbox.port.OutboxPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 기존 {@code ApplicationEventPublisher.publishEvent(...)} 자리를 대신하는 Outbox 발행 창구.
 * 프로듀서(MemberService 등)는 이미 열려 있는 {@code @Transactional} 메서드 안에서 이걸 호출하면
 * 된다 — outbox insert가 도메인 변경과 같은 트랜잭션으로 커밋되므로 REQUIRES_NEW 같은 별도
 * 전파 설정이 필요 없다(정산 배치가 우회한 것과 달리, 여기서는 CDC가 커밋된 WAL만 읽기 때문).
 */
@Component
@RequiredArgsConstructor
public class OutboxEventPublisher {

    private final OutboxPort outboxPort;
    private final ObjectMapper objectMapper;

    public void publish(OutboxEventType eventType, Object payload) {
        outboxPort.save(prepare(eventType, payload));
    }

    /** {@link #prepare}로 미리 만든 행을 저장한다 — 이벤트 id를 도메인 행에 먼저 기록해야 하는 경로(정산 지급요청)가 쓴다. */
    public void publish(OutboxEvent prepared) {
        outboxPort.save(prepared);
    }

    /**
     * 저장하지 않고 outbox 행만 만든다 — 도메인 변경과 outbox 적재를 SQL 한 문장으로 함께 쓰는 경로
     * ({@link com.yeogong.demo.payment.port.OrderStockPort#releaseOrder})가 쓴다. 그 문장이 커밋돼야 행이 생긴다.
     */
    public OutboxEvent prepare(OutboxEventType eventType, Object payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "outbox 이벤트 payload 직렬화에 실패했습니다 - eventType: " + eventType, e);
        }
        return OutboxEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(eventType)
                .payload(json)
                .build();
    }
}

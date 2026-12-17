package com.yeogong.demo.config.mq;

import com.yeogong.demo.outbox.OutboxEventType;

public final class MqConstants {
    private MqConstants() {}

    public static final String DLQ_NAME = "DLQ";
    public static final String DLX_NAME = "DLX";

    // outbox 이벤트는 처리 성격별 큐(outbox.<OutboxQueue 상수명>)로 나뉜다 — 큐 하나에 모든 타입을 섞으면
    // 느린 외부 API 타입(이니시스, 메일)이 쌓일 때 캐시 무효화 같은 가벼운 타입까지 뒤에서 기다려야 하고,
    // 큐 길이·DLQ 유입을 나눠 볼 수 없었다. 어느 타입이 어느 큐인지는 OutboxQueue. 라우팅 키는 큐 이름과 같다.
    public static final String OUTBOX_EVENT_EXCHANGE = "outboxEventExchange";
    public static final String OUTBOX_QUEUE_PREFIX = "outbox.";

    // 큐를 나누기 전의 단일 큐. 새로 발행하는 곳은 없고, 배포 시점에 이미 쌓여 있던 메시지를 마저
    // 소비하려고만 남겨 둔다 — 운영·dev RabbitMQ 큐가 비어 있는 것을 확인한 뒤 선언·소비 코드와 함께 지운다.
    public static final String LEGACY_OUTBOX_EVENT_QUEUE = "outboxEventQueue";

    // 업로드 완료 웹훅이 outbox를 거치지 않고 바로 넣는 업로드 검증 큐. outbox 접두사를 쓰지 않는다 — inbox 처리권이 없는
    // 메시지라 DLQ 소비(isOutboxQueue)가 inbox 행을 찾으러 가면 안 된다.
    public static final String UPLOAD_VERIFICATION_QUEUE = "r2.uploadVerification";

    // outbox 큐(quorum)가 소비자 비정상 종료로 돌려받은 메시지를 다시 전달하는 한도. 넘으면 브로커가 DLX로 보낸다.
    public static final int OUTBOX_QUEUE_DELIVERY_LIMIT = 2;

    // 발행 시 메시지 헤더에 싣는 이벤트 식별자 — DLQ 소비가 본문을 역직렬화하지 않고도 inbox 행을 찾게 한다.
    public static final String BIZ_ID_HEADER = "biz-id";
    public static final String EVENT_TYPE_HEADER = "event-type";

    public static String outboxQueueName(OutboxEventType eventType) {
        return OutboxQueue.of(eventType).queueName();
    }

    // DLQ 소비 시 x-death의 원본 큐가 outbox 소비 큐였는지 판별한다 — 그렇다면 inbox_event에 이미 FAILED가 남아 있다.
    public static boolean isOutboxQueue(String queueName) {
        return LEGACY_OUTBOX_EVENT_QUEUE.equals(queueName)
                || (queueName != null && queueName.startsWith(OUTBOX_QUEUE_PREFIX));
    }
}

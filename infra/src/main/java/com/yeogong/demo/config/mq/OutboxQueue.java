package com.yeogong.demo.config.mq;

import com.yeogong.demo.outbox.OutboxEventType;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.yeogong.demo.outbox.OutboxEventType.*;

/**
 * outbox 이벤트 타입을 어느 RabbitMQ 큐로 보낼지 정한다. 큐 이름은 {@code outbox.<상수명>}이고 라우팅 키도 같다.
 *
 * <p>같은 외부 시스템이나 같은 성격의 처리는 큐 하나로 묶는다. {@code singleMessage}인 큐는 배치 모드를 끈 단건
 * 리스너로 메시지마다 따로 처리한다(prefetch 10) — 이니시스 호출과 회원 탈퇴 후처리처럼 외부 시스템 상태를 바꾸는 처리와 FCM 알림은
 * 한 건의 실패가 다른 건에 섞이지 않게 하기 위해서다. 나머지 큐는 최대 15건씩 묶어 받는다.</p>
 */
public enum OutboxQueue {

    // 이니시스 AML 파트너 등록·수정·연락처 재동기화와 정산 지급요청(지급요청만 재시도 없이 실패 즉시 DLQ).
    INICIS(true, PLATFORM_PARTNER_REGISTER, PLATFORM_PARTNER_UPDATE, PLATFORM_PARTNER_CONTACT_SYNC, SETTLEMENT_TRANSFER),
    // 회원 탈퇴 후처리와 회원 캐시 무효화.
    MEMBER(true, MEMBER_UPDATE, MEMBER_DELETE),
    // 캐시 무효화와 자동완성 색인 동기화 — 다시 실행해도 결과가 같아 묶음으로 처리한다.
    CACHE(false, MAINTENANCE_REDIS_EVICT, PERFORMANCE_DETAIL_CACHE_EVICT, CONSENT_DOCUMENT_CACHE_EVICT,
            URGENT_NOTICE_CACHE_EVICT, PERFORMANCE_AUTOCOMPLETE_SYNC, FESTIVAL_CARD_CACHE_EVICT),
    MEMBER_REJECTED_MAIL(false, OutboxEventType.MEMBER_REJECTED_MAIL),
    TICKET_MAIL(false, OutboxEventType.TICKET_MAIL),
    INQUIRY_CREATED_SLACK(false, OutboxEventType.INQUIRY_CREATED_SLACK),
    CREATOR_WHITELIST_BYPASS_SLACK(false, OutboxEventType.CREATOR_WHITELIST_BYPASS_SLACK),
    PAYMENT_WEBHOOK_REORDER_SLACK(false, OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK),
    // FCM 알림 2종. 발송 경로(sendAlarm)와 처리 방식이 같아 큐 하나로 묶는다. 이벤트 하나가 수신자 한 명이라 1건씩 처리해,
    // 한 사람의 실패가 다른 사람의 재발송으로 번지지 않게 한다.
    NOTIFICATION(true, TICKET_NOTIFICATION, PERFORMANCE_NOTICE_NOTIFICATION),
    // 사용자 로그 적재. 지금 발행하는 건 USER_LOG_BATCH(UserLogFlushService)뿐이고, USER_LOG는 묶음 적재로 바뀌기 전에
    // 쌓인 outbox 행과 inbox 기록을 읽으려고 타입만 남아 있다 — 같은 bulk insert라 큐를 나눌 이유가 없다.
    USER_LOG(false, OutboxEventType.USER_LOG, USER_LOG_BATCH),
    R2_OBJECT_UPLOAD(false, OutboxEventType.R2_OBJECT_UPLOAD);

    private static final Map<OutboxEventType, OutboxQueue> BY_EVENT_TYPE = new EnumMap<>(OutboxEventType.class);

    static {
        for (OutboxQueue queue : values()) {
            for (OutboxEventType type : queue.eventTypes) {
                if (BY_EVENT_TYPE.put(type, queue) != null) {
                    throw new IllegalStateException("outbox 이벤트 타입이 두 큐에 배정됨: " + type);
                }
            }
        }
        // 새 OutboxEventType을 추가하고 큐 배정을 빠뜨리면 기동 시점에 바로 알 수 있게 한다.
        for (OutboxEventType type : OutboxEventType.values()) {
            if (!BY_EVENT_TYPE.containsKey(type)) {
                throw new IllegalStateException("큐가 배정되지 않은 outbox 이벤트 타입: " + type);
            }
        }
    }

    private final boolean singleMessage;
    private final List<OutboxEventType> eventTypes;

    OutboxQueue(boolean singleMessage, OutboxEventType... eventTypes) {
        this.singleMessage = singleMessage;
        this.eventTypes = List.of(eventTypes);
    }

    public static OutboxQueue of(OutboxEventType eventType) {
        return BY_EVENT_TYPE.get(eventType);
    }

    public String queueName() {
        return MqConstants.OUTBOX_QUEUE_PREFIX + name();
    }

    public boolean isSingleMessage() {
        return singleMessage;
    }
}

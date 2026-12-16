package com.yeogong.demo.config.mq;

import com.yeogong.demo.outbox.OutboxEventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("OutboxQueue — 이벤트 타입별 큐 배정")
class OutboxQueueTest {

    @ParameterizedTest
    @EnumSource(value = OutboxEventType.class, names = {
            "PLATFORM_PARTNER_REGISTER", "PLATFORM_PARTNER_UPDATE", "PLATFORM_PARTNER_CONTACT_SYNC", "SETTLEMENT_TRANSFER"})
    @DisplayName("이니시스 호출 타입은 outbox.INICIS 큐 하나로 모이고 1건씩 받는다")
    void inicisTypes(OutboxEventType type) {
        assertThat(OutboxQueue.of(type)).isEqualTo(OutboxQueue.INICIS);
        assertThat(MqConstants.outboxQueueName(type)).isEqualTo("outbox.INICIS");
        assertThat(OutboxQueue.INICIS.isSingleMessage()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = OutboxEventType.class, names = {"MEMBER_UPDATE", "MEMBER_DELETE"})
    @DisplayName("회원 타입은 outbox.MEMBER 큐 하나로 모이고 1건씩 받는다")
    void memberTypes(OutboxEventType type) {
        assertThat(OutboxQueue.of(type)).isEqualTo(OutboxQueue.MEMBER);
        assertThat(OutboxQueue.MEMBER.isSingleMessage()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = OutboxEventType.class, names = {
            "MAINTENANCE_REDIS_EVICT", "PERFORMANCE_DETAIL_CACHE_EVICT", "CONSENT_DOCUMENT_CACHE_EVICT",
            "URGENT_NOTICE_CACHE_EVICT", "PERFORMANCE_AUTOCOMPLETE_SYNC"})
    @DisplayName("캐시 무효화·자동완성 동기화 타입은 outbox.CACHE 큐 하나로 모이고 묶음으로 받는다")
    void cacheTypes(OutboxEventType type) {
        assertThat(OutboxQueue.of(type)).isEqualTo(OutboxQueue.CACHE);
        assertThat(OutboxQueue.CACHE.isSingleMessage()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = OutboxEventType.class, names = {"TICKET_NOTIFICATION", "PERFORMANCE_NOTICE_NOTIFICATION"})
    @DisplayName("FCM 알림 두 타입은 outbox.NOTIFICATION 큐 하나로 모이고 1건씩 받는다")
    void notificationTypes(OutboxEventType type) {
        assertThat(OutboxQueue.of(type)).isEqualTo(OutboxQueue.NOTIFICATION);
        assertThat(MqConstants.outboxQueueName(type)).isEqualTo("outbox.NOTIFICATION");
        assertThat(OutboxQueue.NOTIFICATION.queueName()).isEqualTo("outbox.NOTIFICATION");
        assertThat(OutboxQueue.NOTIFICATION.isSingleMessage()).isTrue();
    }

    @Test
    @DisplayName("통합된 알림 큐 이름(outbox.NOTIFICATION)은 DLQ 기록에서 outbox 경로로 분류된다")
    void notificationQueue_isOutboxQueue() {
        assertThat(MqConstants.isOutboxQueue("outbox.NOTIFICATION")).isTrue();
    }

    @Test
    @DisplayName("옛 알림 큐 상수(TICKET_NOTIFICATION·PERFORMANCE_NOTICE_NOTIFICATION)는 더 이상 없다")
    void legacyNotificationQueues_removed() {
        assertThat(java.util.Arrays.stream(OutboxQueue.values()).map(Enum::name))
                .doesNotContain("TICKET_NOTIFICATION", "PERFORMANCE_NOTICE_NOTIFICATION");
    }

    @ParameterizedTest
    @EnumSource(value = OutboxEventType.class, names = {"USER_LOG", "USER_LOG_BATCH"})
    @DisplayName("사용자 로그 두 타입은 outbox.USER_LOG 큐 하나로 모인다")
    void userLogTypes(OutboxEventType type) {
        assertThat(OutboxQueue.of(type)).isEqualTo(OutboxQueue.USER_LOG);
    }

    @Test
    @DisplayName("결제 웹훅 순서 역전 Slack 알림은 전용 큐 outbox.PAYMENT_WEBHOOK_REORDER_SLACK로 가고 묶음으로 받는다")
    void paymentWebhookReorderSlack_hasDedicatedQueue() {
        OutboxEventType type = OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK;

        assertThat(OutboxQueue.of(type)).isEqualTo(OutboxQueue.PAYMENT_WEBHOOK_REORDER_SLACK);
        assertThat(MqConstants.outboxQueueName(type)).isEqualTo("outbox.PAYMENT_WEBHOOK_REORDER_SLACK");
        assertThat(OutboxQueue.PAYMENT_WEBHOOK_REORDER_SLACK.isSingleMessage()).isFalse();
    }

    @Test
    @DisplayName("모든 이벤트 타입이 큐에 배정되고, 큐 이름은 모두 outbox 접두사를 쓴다")
    void everyTypeHasQueue() {
        for (OutboxEventType type : OutboxEventType.values()) {
            assertThat(OutboxQueue.of(type)).isNotNull();
            assertThat(MqConstants.isOutboxQueue(MqConstants.outboxQueueName(type))).isTrue();
        }
    }
}

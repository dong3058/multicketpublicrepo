package com.yeogong.demo.outbox.service;

import com.yeogong.demo.outbox.port.OutboxPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.outbox.port.OutboxEventRetrier;
import com.yeogong.demo.outbox.InboxEvent;
import com.yeogong.demo.outbox.OutboxCdcMessage;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.dto.InboxEventDetailResponse;
import com.yeogong.demo.outbox.dto.InboxEventListRequest;
import com.yeogong.demo.outbox.dto.InboxEventListResponse;
import com.yeogong.demo.outbox.exception.InvalidInboxEventStatusTransitionException;
import com.yeogong.demo.outbox.exception.UnsupportedInboxEventRetryException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.Set;

/**
 * inbox_event 기반 관리자 조회/재실행 창구 — 옛 {@code FailedEventService}(failed_event 테이블)를
 * 완전히 대체한다. 다운스트림 큐(memberEventQueue 등)가 {@code RabbitMqManager}의
 * outboxEventQueue 소비 로직 안으로 직접 흡수되면서, "실패"가 항상 inbox_event.event_id 하나로
 * 귀결되므로 별도 테이블 없이 이 하나로 관리자 조회/재실행이 가능해졌다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InboxEventService {

    private final OutboxPort outboxPort;
    private final ObjectMapper objectMapper;
    private final OutboxEventRetrier rabbitMqManager;

    // 재실행해도 안전하다고 확인된 6종만 자동 재실행을 허용한다 — 옛 FailedEventService.retry()의
    // R2_OBJECT_UPLOAD/MEMBER_UPDATE/MEMBER_DELETE 3종 판단을 그대로 계승하고,
    // 이 세션에서 새로 outbox로 옮겨진 나머지 타입도 같은 기준(재실행해도 부작용이 중복되지 않는가)으로
    // 판단해 추가했다.
    //   - MEMBER_UPDATE/MEMBER_DELETE: Redis/공연정리/OAuth unlink/이니시스 파트너 탈퇴 표시 모두 재실행에
    //     안전(멱등 또는 이미 처리된 상태를 흡수).
    //   - R2_OBJECT_UPLOAD: is_updated=true로 세팅하는 멱등한 bulk update.
    //   - MAINTENANCE_REDIS_EVICT: 캐시 키 삭제라 멱등.
    //   - INQUIRY_CREATED_SLACK: 중복 발송돼도 내부 관리자 채널에 한 번 더 알림이 갈 뿐이라 저위험.
    //   - PERFORMANCE_DETAIL_CACHE_EVICT: Caffeine Cache.invalidate(key)라 멱등 — 재실행해도 이미
    //     비어 있는 캐시 엔트리를 다시 지우는 것뿐이다.
    //   - URGENT_NOTICE_CACHE_EVICT/PERFORMANCE_AUTOCOMPLETE_SYNC: 캐시 키 삭제 또는 커밋된 DB 상태로
    //     다시 맞추는 동작이라 멱등.
    //   - PLATFORM_PARTNER_REGISTER/PLATFORM_PARTNER_UPDATE: 이니시스 AML 정보등록은 같은 idMall INS 중복을 거절하지만
    //     PlatformPartnerClientService가 INS 중복(02/04)은 UPD로, UPD 미등록(04)은 INS로 다시 보내므로 같은 요청을
    //     다시 보내도 결과가 같다.
    //   - CREATOR_WHITELIST_BYPASS_SLACK: INQUIRY_CREATED_SLACK과 동일한 이유로 저위험(FYI 알림
    //     중복 발송뿐, 회원 상태 변경은 이미 끝난 뒤라 다시 일어나지 않는다).
    //   - PAYMENT_WEBHOOK_REORDER_SLACK: 같은 이유로 저위험(관리자 채널 알림 중복뿐, 주문 상태는 바꾸지 않는다).
    //   - TICKET_NOTIFICATION / PERFORMANCE_NOTICE_NOTIFICATION: 이벤트 하나가 수신자 한 명이고, 기기가 알림 기록의 읽음
    //     여부로 이미 받은 알림을 거르므로 다시 보내도 사용자에게는 한 번만 보인다. 알림 기록은 처음 처리권을 잡을 때 이미 만들어졌다.
    // 제외한 타입:
    //   - SETTLEMENT_TRANSFER: 조회만 열어 두고 재실행·확인 처리를 막는다(InboxEvent.assertRetryable/assertIgnorable).
    //     실패한 지급요청은 이니시스에 실제로 접수됐는지 모르는 상태라, 관리자가 이니시스 송금결과와 대조한 뒤 정산 관리 API
    //     (새 X-Request-ID로 재시도, 결과 정정)로 처리하고 그 API가 inbox도 함께 바꾼다.
    //   - TICKET_MAIL: 메일은 한 번만 시도한다(RabbitMqManager.ONE_SHOT_TYPES). 재실행하면 같은 메일이 중복으로 간다.
    //   - MEMBER_REJECTED_MAIL: 재실행하면 사용자에게 안내 메일이 중복 발송된다.
    //   - PLATFORM_PARTNER_CONTACT_SYNC: 연락처 재동기화 — 중복 호출의 실제 영향(멱등 여부)이 확인되지
    //     않아 보수적으로 제외한다. 필요하면 관리자가 원본 payload(getDetail)를 보고 직접 판단해서
    //     별도로 처리한다.
    private static final Set<OutboxEventType> RETRY_SAFE_TYPES = EnumSet.of(
            OutboxEventType.MEMBER_UPDATE,
            OutboxEventType.MEMBER_DELETE,
            OutboxEventType.R2_OBJECT_UPLOAD,
            OutboxEventType.MAINTENANCE_REDIS_EVICT,
            OutboxEventType.INQUIRY_CREATED_SLACK,
            OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT,
            OutboxEventType.FESTIVAL_CARD_CACHE_EVICT,
            // 아래 2개는 커밋된 DB 상태로 Redis를 다시 맞추거나 키를 지우는 동작이라 재실행해도 결과가 같다.
            OutboxEventType.URGENT_NOTICE_CACHE_EVICT,
            OutboxEventType.PERFORMANCE_AUTOCOMPLETE_SYNC,
            // 이니시스 AML 파트너 정보등록은 INS 중복·UPD 미등록을 서로 바꿔 다시 보내므로 재실행해도 결과가 같다 — 재실행 안전.
            OutboxEventType.PLATFORM_PARTNER_REGISTER,
            OutboxEventType.PLATFORM_PARTNER_UPDATE,
            OutboxEventType.CREATOR_WHITELIST_BYPASS_SLACK,
            OutboxEventType.PAYMENT_WEBHOOK_REORDER_SLACK,
            OutboxEventType.TICKET_NOTIFICATION,
            OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION,
            // 사용자 로그 적재는 bulk insert와 DONE 표시가 한 트랜잭션이다(RabbitMqManager.DONE_IN_SAME_TRANSACTION_TYPES) —
            // FAILED나 멈춘 RECEIVED라면 삽입도 롤백됐거나 커밋 전이었으므로, 다시 실행해도 로그가 중복되지 않는다.
            OutboxEventType.USER_LOG,
            OutboxEventType.USER_LOG_BATCH);

    @Transactional(readOnly = true)
    public InboxEventListResponse getList(InboxEventListRequest request) {
        return outboxPort.getList(request);
    }

    @Transactional(readOnly = true)
    public InboxEventDetailResponse getDetail(Long id) {
        return InboxEventDetailResponse.of(findById(id), objectMapper);
    }

    // IGNORED는 "확인했다"는 의미로만 쓰인다 - 재처리 로직은 여기서 수행하지 않는다. 처리권이 남은 RECEIVED는
    // 아직 처리 중일 수 있어 거부한다.
    @Transactional
    public void acknowledge(Long id) {
        findById(id).assertIgnorable();
        if (!outboxPort.ignoreIfStopped(id)) {
            throw new InvalidInboxEventStatusTransitionException(
                    "처리 중인 이벤트는 확인 처리할 수 없습니다. 처리권(5분)이 만료된 뒤 다시 시도해 주세요. id=" + id);
        }
    }

    // 저장된 payload로 원래 소비 로직(RabbitMqManager.processByType과 동일한 스위치)을 다시
    // 수행하고, 성공하면 DONE으로 표시한다. RETRY_SAFE_TYPES에 없는 타입이거나, FAILED도 처리가 멈춘
    // RECEIVED(처리권 만료)도 아닌 건은 400으로 거부한다 — 그 경우 acknowledge로 확인만 남긴다.
    //
    // 이 메서드 자체는 @Transactional을 걸지 않는다 — rabbitMqManager.retryOutboxEvent(...)가
    // 재실행 실패 시 markFailed(새 failure_reason)를 남기고 예외를 던지는데, 여기를
    // @Transactional로 감싸면 그 예외 전파로 트랜잭션 전체가 롤백되어 방금 남긴 markFailed
    // 기록까지 함께 사라진다(옛 FailedEventService.retry()와 동일한 이유로 @Transactional을
    // 걸지 않는다).
    public void retry(Long id) {
        InboxEvent inboxEvent = findById(id);
        inboxEvent.assertRetryable();
        if (!RETRY_SAFE_TYPES.contains(inboxEvent.getEventType())) {
            throw new UnsupportedInboxEventRetryException(
                    "재실행을 지원하지 않는 이벤트 타입입니다 - eventType: " + inboxEvent.getEventType()
                            + ". acknowledge 처리로 확인만 남겨주세요.");
        }

        rabbitMqManager.retryOutboxEvent(new OutboxCdcMessage(
                inboxEvent.getEventId(), inboxEvent.getEventType(), inboxEvent.getPayload(), inboxEvent.getOccurredAt()));
        log.info("inbox 이벤트 재실행 완료 - id: {}, eventType: {}", id, inboxEvent.getEventType());
    }

    private InboxEvent findById(Long id) {
        return outboxPort.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 inbox 이벤트입니다. id=" + id));
    }
}

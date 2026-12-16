package com.yeogong.demo.outbox.port;

import com.yeogong.demo.outbox.InboxEvent;
import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.outbox.dto.InboxEventListRequest;
import com.yeogong.demo.outbox.dto.InboxEventListResponse;
import java.util.Optional;
import java.util.UUID;

/** outbox 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.outbox.adapter.OutboxPersistenceAdapter}가 맡는다. */
public interface OutboxPort {

    Optional<InboxEvent> findById(Long id);

    InboxEventListResponse getList(InboxEventListRequest request);

    /** FAILED이거나 처리권이 만료된 RECEIVED면 IGNORED로 바꾸고 true, 처리 중이거나 다른 상태면 false. */
    boolean ignoreIfStopped(Long id);

    OutboxEvent save(OutboxEvent entity);

    /**
     * 원본 도메인 결과를 관리자가 정정할 때 그 이벤트의 inbox 상태를 맞춘다. 아직 처리 중(처리권 유효)이거나 inbox 행이 없으면 0.
     *
     * @param reason null이면 기존 실패 사유를 유지한다
     */
    int overrideInboxStatus(UUID eventId, InboxEventStatus status, String reason);
}

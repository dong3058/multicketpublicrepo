package com.yeogong.demo.outbox.adapter;

import com.yeogong.demo.outbox.InboxEvent;
import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.outbox.dto.InboxEventListRequest;
import com.yeogong.demo.outbox.dto.InboxEventListResponse;
import com.yeogong.demo.outbox.port.OutboxPort;
import com.yeogong.demo.outbox.repository.InboxEventAdvanceRepository;
import com.yeogong.demo.outbox.repository.InboxEventJpaRepository;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.outbox.repository.OutboxEventRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link OutboxPort}의 JPA/QueryDSL/JDBC 구현 — {@link InboxEventJpaRepository}, {@link InboxEventAdvanceRepository}, {@link OutboxEventRepository}, {@link InboxEventRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class OutboxPersistenceAdapter implements OutboxPort {

    private final InboxEventJpaRepository inboxEventJpaRepository;
    private final InboxEventAdvanceRepository inboxEventAdvanceRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final InboxEventRepository inboxEventRepository;

    @Override
    public Optional<InboxEvent> findById(Long id) {
        return inboxEventJpaRepository.findById(id);
    }

    @Override
    public InboxEventListResponse getList(InboxEventListRequest request) {
        return inboxEventAdvanceRepository.getList(request);
    }

    @Override
    public boolean ignoreIfStopped(Long id) {
        return inboxEventJpaRepository.ignoreIfStopped(id) == 1;
    }

    @Override
    public OutboxEvent save(OutboxEvent entity) {
        return outboxEventRepository.save(entity);
    }

    @Override
    public int overrideInboxStatus(UUID eventId, InboxEventStatus status, String reason) {
        return inboxEventRepository.overrideStatus(eventId, status, reason);
    }
}

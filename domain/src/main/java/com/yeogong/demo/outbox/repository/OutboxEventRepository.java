package com.yeogong.demo.outbox.repository;

import com.yeogong.demo.outbox.OutboxEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

// 원래(CDC)는 애플리케이션이 조회 없이 save()만 썼다. 임시(fix/cdcToDataPollingTemp)로
// OutboxPollingScheduler가 findByPublishedAtIsNullOrderByIdAsc(...)로 이 테이블을 직접 폴링한다 —
// CDC(OutboxCdcEngine)가 되돌아오면 이 조회 메서드도 함께 되돌린다(자세한 배경은 docs/OUTBOX_CDC_FLOW_DEV.md 참고).
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    List<OutboxEvent> findByPublishedAtIsNullOrderByIdAsc(Pageable pageable);

    // DLQ 도착 메시지의 본문이 깨져 있을 때, 같은 event_id로 DB에 남아 있는 원본 payload를 복구하는 용도
    // (RabbitMqManager.recordDeadLetteredTransfer) — event_id는 unique라 row가 하나뿐이다.
    Optional<OutboxEvent> findByEventId(UUID eventId);
}

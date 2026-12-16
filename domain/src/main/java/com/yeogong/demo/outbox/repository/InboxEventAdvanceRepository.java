package com.yeogong.demo.outbox.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.outbox.InboxEvent;
import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.outbox.QInboxEvent;
import com.yeogong.demo.outbox.dto.InboxEventListDto;
import com.yeogong.demo.outbox.dto.InboxEventListRequest;
import com.yeogong.demo.outbox.dto.InboxEventListResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;

@RequiredArgsConstructor
@Repository
public class InboxEventAdvanceRepository {

    private final JPAQueryFactory jpaQueryFactory;

    private static final QInboxEvent inboxEvent = QInboxEvent.inboxEvent;

    // 최근 이벤트가 먼저 보이도록 내림차순 - 옛 FailedEventAdvanceRepository와 동일한 커서 방향(id.lt).
    public InboxEventListResponse getList(InboxEventListRequest request) {
        BooleanBuilder builder = buildFilter(request);

        List<InboxEvent> events = jpaQueryFactory
                .selectFrom(inboxEvent)
                .where(builder)
                .orderBy(inboxEvent.id.desc())
                .limit(11)
                .fetch();

        boolean hasNext = events.size() > 10;
        List<InboxEventListDto> data = (hasNext ? events.subList(0, 10) : events)
                .stream()
                .map(InboxEventListDto::from)
                .toList();

        return new InboxEventListResponse(data, hasNext, request.getStatus(), request.getEventType());
    }

    private BooleanBuilder buildFilter(InboxEventListRequest request) {
        BooleanBuilder builder = new BooleanBuilder();
        builder.and(inboxEvent.id.lt(request.getCursorId() == 0 ? Long.MAX_VALUE : request.getCursorId()));

        if (request.getStatus() != null) builder.and(inboxEvent.status.eq(request.getStatus()));
        if (request.getEventType() != null) builder.and(inboxEvent.eventType.eq(request.getEventType()));

        return builder;
    }
}

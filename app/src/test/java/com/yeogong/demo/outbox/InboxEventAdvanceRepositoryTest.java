package com.yeogong.demo.outbox;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.outbox.repository.InboxEventAdvanceRepository;
import com.yeogong.demo.outbox.dto.InboxEventListDto;
import com.yeogong.demo.outbox.dto.InboxEventListRequest;
import com.yeogong.demo.outbox.dto.InboxEventListResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link InboxEventAdvanceRepository#getList} 실제 쿼리 검증.
 *
 * <ul>
 *   <li>실 PostgreSQL 사용 (Replace.NONE) — application-test.yaml 기반</li>
 *   <li>각 테스트는 기본 @Transactional 롤백으로 격리</li>
 *   <li>JpaConfig import → JPAQueryFactory 제공</li>
 * </ul>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, InboxEventAdvanceRepository.class})
@DisplayName("InboxEventAdvanceRepository — getList 실제 쿼리 검증")
class InboxEventAdvanceRepositoryTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private InboxEventAdvanceRepository inboxEventAdvanceRepository;

    private InboxEvent persist(OutboxEventType eventType) {
        return persist(eventType, InboxEventStatus.FAILED);
    }

    private InboxEvent persist(OutboxEventType eventType, InboxEventStatus status) {
        InboxEvent inboxEvent = new InboxEvent();
        ReflectionTestUtils.setField(inboxEvent, "eventId", UUID.randomUUID());
        ReflectionTestUtils.setField(inboxEvent, "eventType", eventType);
        ReflectionTestUtils.setField(inboxEvent, "payload", "{\"key\":\"value\"}");
        ReflectionTestUtils.setField(inboxEvent, "status", status);
        ReflectionTestUtils.setField(inboxEvent, "occurredAt", LocalDateTime.now());
        return em.persist(inboxEvent);
    }

    @Test
    @DisplayName("커서 없이 조회하면 최신순(id desc)으로 반환된다")
    void getList_ordersByIdDescending() {
        persist(OutboxEventType.USER_LOG);
        persist(OutboxEventType.MEMBER_DELETE);
        persist(OutboxEventType.MAINTENANCE_REDIS_EVICT);
        em.flush();
        em.clear();

        InboxEventListRequest request = new InboxEventListRequest();
        InboxEventListResponse response = inboxEventAdvanceRepository.getList(request);

        List<InboxEventListDto> data = response.getData();
        assertThat(data).hasSize(3);
        assertThat(data.get(0).getEventType()).isEqualTo(OutboxEventType.MAINTENANCE_REDIS_EVICT);
        assertThat(data.get(1).getEventType()).isEqualTo(OutboxEventType.MEMBER_DELETE);
        assertThat(data.get(2).getEventType()).isEqualTo(OutboxEventType.USER_LOG);
        assertThat(response.getHasNext()).isFalse();
    }

    @Test
    @DisplayName("cursorId보다 작은(더 오래된) 항목만 반환한다")
    void getList_cursorId_returnsOlderThanCursor() {
        InboxEvent first = persist(OutboxEventType.USER_LOG);
        InboxEvent second = persist(OutboxEventType.MEMBER_DELETE);
        em.flush();
        em.clear();

        InboxEventListRequest request = new InboxEventListRequest();
        request.setCursorId(second.getId());
        InboxEventListResponse response = inboxEventAdvanceRepository.getList(request);

        assertThat(response.getData()).hasSize(1);
        assertThat(response.getData().get(0).getId()).isEqualTo(first.getId());
    }

    @Test
    @DisplayName("status 필터를 지정하면 해당 상태만 반환한다")
    void getList_filtersByStatus() {
        InboxEvent failed = persist(OutboxEventType.USER_LOG, InboxEventStatus.FAILED);
        InboxEvent done = persist(OutboxEventType.MEMBER_DELETE, InboxEventStatus.DONE);
        em.flush();
        em.clear();

        InboxEventListRequest request = new InboxEventListRequest();
        request.setStatus(InboxEventStatus.DONE);
        InboxEventListResponse response = inboxEventAdvanceRepository.getList(request);

        assertThat(response.getData()).hasSize(1);
        assertThat(response.getData().get(0).getId()).isEqualTo(done.getId());
        assertThat(failed.getStatus()).isEqualTo(InboxEventStatus.FAILED);
    }

    @Test
    @DisplayName("eventType 필터를 지정하면 해당 타입만 반환한다")
    void getList_filtersByEventType() {
        persist(OutboxEventType.MEMBER_DELETE);
        persist(OutboxEventType.USER_LOG);
        em.flush();
        em.clear();

        InboxEventListRequest request = new InboxEventListRequest();
        request.setEventType(OutboxEventType.USER_LOG);
        InboxEventListResponse response = inboxEventAdvanceRepository.getList(request);

        assertThat(response.getData()).hasSize(1);
        assertThat(response.getData().get(0).getEventType()).isEqualTo(OutboxEventType.USER_LOG);
    }

    @Test
    @DisplayName("11건 초과 시 10건만 반환하고 hasNext는 true다")
    void getList_hasNext_whenMoreThanPageSize() {
        for (int i = 0; i < 11; i++) {
            persist(OutboxEventType.USER_LOG);
        }
        em.flush();
        em.clear();

        InboxEventListResponse response = inboxEventAdvanceRepository.getList(new InboxEventListRequest());

        assertThat(response.getData()).hasSize(10);
        assertThat(response.getHasNext()).isTrue();
    }
}

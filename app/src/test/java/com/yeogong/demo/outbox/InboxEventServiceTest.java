package com.yeogong.demo.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.config.mq.RabbitMqManager;
import com.yeogong.demo.outbox.adapter.OutboxPersistenceAdapter;
import com.yeogong.demo.outbox.repository.InboxEventAdvanceRepository;
import com.yeogong.demo.outbox.repository.OutboxEventRepository;
import com.yeogong.demo.outbox.repository.InboxEventJpaRepository;
import com.yeogong.demo.outbox.service.InboxEventService;
import com.yeogong.demo.outbox.dto.InboxEventDetailResponse;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link InboxEventService#getDetail}이 실제 Postgres에 저장된 payload를 다시 읽어와
 * {@link InboxEventDetailResponse}로 정확히 변환하는지 검증한다. {@code InboxEventDetailResponseTest}는
 * 메모리 상의 {@link InboxEvent}를 직접 만들어 파싱 로직만 단위 검증하는 것과 달리, 여기서는
 * em.persist → em.clear로 영속성 컨텍스트를 비운 뒤 실제 조회 경로(repository → service)를 그대로 탄다.
 * retry()/acknowledge()의 분기 로직(재실행 허용 타입 판단 등)은 {@link InboxEventServiceRetryTest}
 * (순수 Mockito 단위 테스트) 담당이다.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, InboxEventAdvanceRepository.class})
@DisplayName("InboxEventService — getDetail 실제 DB 조회/payload 변환 검증")
class InboxEventServiceTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private InboxEventJpaRepository inboxEventJpaRepository;

    @Autowired
    private InboxEventAdvanceRepository inboxEventAdvanceRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private InboxEventService inboxEventService;

    @BeforeEach
    void setUp() {
        // 이 클래스는 getDetail()의 실제 DB 조회 경로만 검증하므로, retry()에서만 쓰이는
        // RabbitMqManager는 mock으로 채워 넣기만 하고 상호작용 검증은 하지 않는다.
        OutboxPersistenceAdapter outboxPort = new OutboxPersistenceAdapter(inboxEventJpaRepository,
                inboxEventAdvanceRepository, mock(OutboxEventRepository.class),
                mock(com.yeogong.demo.outbox.repository.InboxEventRepository.class));
        inboxEventService = new InboxEventService(outboxPort, objectMapper, mock(RabbitMqManager.class));
    }

    private InboxEvent persist(String payload) {
        InboxEvent inboxEvent = new InboxEvent();
        ReflectionTestUtils.setField(inboxEvent, "eventId", UUID.randomUUID());
        ReflectionTestUtils.setField(inboxEvent, "eventType", OutboxEventType.MEMBER_DELETE);
        ReflectionTestUtils.setField(inboxEvent, "payload", payload);
        ReflectionTestUtils.setField(inboxEvent, "status", InboxEventStatus.FAILED);
        ReflectionTestUtils.setField(inboxEvent, "failureReason", "reason");
        ReflectionTestUtils.setField(inboxEvent, "occurredAt", LocalDateTime.now());
        em.persist(inboxEvent);
        em.flush();
        em.clear();
        return inboxEvent;
    }

    @Test
    @DisplayName("DB에 저장된 유효한 JSON payload는 조회 시 객체 노드로 파싱된다")
    void getDetail_validJsonPayload_parsesToObjectNode() {
        InboxEvent saved = persist("{\"memberId\":1,\"type\":\"DELETE\"}");

        InboxEventDetailResponse response = inboxEventService.getDetail(saved.getId());

        assertThat(response.getPayload().isObject()).isTrue();
        assertThat(response.getPayload().get("memberId").asLong()).isEqualTo(1L);
        assertThat(response.getPayload().get("type").asText()).isEqualTo("DELETE");
    }

    @Test
    @DisplayName("DB에 저장된, JSON이 아닌 payload는 조회 시 원본 문자열을 담은 텍스트 노드로 반환된다")
    void getDetail_nonJsonPayload_fallsBackToTextNode() {
        String raw = "this is not json";
        InboxEvent saved = persist(raw);

        InboxEventDetailResponse response = inboxEventService.getDetail(saved.getId());

        assertThat(response.getPayload().isTextual()).isTrue();
        assertThat(response.getPayload().asText()).isEqualTo(raw);
    }
}

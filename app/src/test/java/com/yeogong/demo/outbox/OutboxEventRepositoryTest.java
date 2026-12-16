package com.yeogong.demo.outbox;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.outbox.repository.OutboxEventRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OutboxEventRepository#findByPublishedAtIsNullOrderByIdAsc} — 임시(task.md,
 * fix/cdcToDataPollingTemp) {@code OutboxPollingScheduler}가 폴링 대상을 고르는 데 쓰는 쿼리다.
 * "이미 발행한 row는 다시 집어가지 않는다"/"id 오름차순"/"limit"가 실제로 지켜지는지가 핵심이라
 * Mockito 리포지토리로는 검증할 수 없다.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@DisplayName("OutboxEventRepository — 폴링 대상 조회")
class OutboxEventRepositoryTest {

    @Autowired
    private OutboxEventRepository outboxEventRepository;
    @Autowired
    private TestEntityManager entityManager;

    private OutboxEvent save(String payload) {
        OutboxEvent event = OutboxEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(OutboxEventType.MEMBER_UPDATE)
                .payload(payload)
                .build();
        return entityManager.persistAndFlush(event);
    }

    @Test
    @DisplayName("published_at이 NULL인 row만 id 오름차순으로 돌려준다")
    void findByPublishedAtIsNullOrderByIdAsc_returnsOnlyUnpublished_inIdOrder() {
        OutboxEvent first = save("first");
        OutboxEvent second = save("second");
        OutboxEvent third = save("third");
        third.markPublished();
        entityManager.persistAndFlush(third);
        entityManager.clear();

        List<OutboxEvent> result = outboxEventRepository
                .findByPublishedAtIsNullOrderByIdAsc(PageRequest.of(0, 200));

        assertThat(result).extracting(OutboxEvent::getId)
                .containsExactly(first.getId(), second.getId());
    }

    @Test
    @DisplayName("대상이 없으면 빈 리스트를 돌려준다")
    void findByPublishedAtIsNullOrderByIdAsc_noneUnpublished_returnsEmpty() {
        OutboxEvent onlyEvent = save("only");
        onlyEvent.markPublished();
        entityManager.persistAndFlush(onlyEvent);
        entityManager.clear();

        List<OutboxEvent> result = outboxEventRepository
                .findByPublishedAtIsNullOrderByIdAsc(PageRequest.of(0, 200));

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("Pageable 크기만큼만 가져온다 — 나머지는 다음 폴링에서 이어서 처리된다")
    void findByPublishedAtIsNullOrderByIdAsc_capsAtPageSize() {
        OutboxEvent first = save("first");
        save("second");
        save("third");
        entityManager.clear();

        List<OutboxEvent> result = outboxEventRepository
                .findByPublishedAtIsNullOrderByIdAsc(PageRequest.of(0, 1));

        assertThat(result).extracting(OutboxEvent::getId).containsExactly(first.getId());
    }
}

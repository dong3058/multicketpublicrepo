package com.yeogong.demo.outbox.cdc;

import com.yeogong.demo.config.mq.MqConstants;
import com.yeogong.demo.outbox.OutboxCdcMessage;
import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.outbox.repository.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 임시(task.md, fix/cdcToDataPollingTemp 2번) — 30초마다 outbox_event 테이블의 미발행 row를 직접
 * 폴링(polling publisher 패턴)해 이벤트 타입별 RabbitMQ 큐({@code outbox.<타입명>})로 발행한다. 카테고리/공연
 * 단위로 나눌 대상이 없고 한 번에 최대 {@link #BATCH_SIZE}건만 훑는 가벼운 작업이라, Spring Batch
 * Job/Step(과거 {@code OutboxPollingTasklet}/{@code OutboxPollingBatchConfig})을 거치지 않고 이
 * 메서드 하나가 조회/발행/표시를 전부 겸한다 — 10분 주기에서 30초 주기로 바꾸면서 매번 새 Job을
 * 런칭하는 방식은 {@code BATCH_JOB_INSTANCE}/{@code BATCH_JOB_EXECUTION}에 실행 메타데이터만
 * 하루 수천 건씩 쌓이는 대가가 더 이상 파티셔닝도 안 하는 단일 Tasklet 하나에 비해 과했다.
 *
 * <p>메서드 전체가 트랜잭션 하나로 묶인다({@code @Transactional}) — 배치 중간 항목에서 예외가 나면
 * (RabbitMQ 발행 실패 등) 전체가 롤백되어 이번 배치 전원의 {@link OutboxEvent#markPublished()}가
 * 취소된다. 이미 앞서 성공적으로 발행된 항목의 MQ 메시지 자체는 되돌릴 수 없으므로 다음 폴링에서
 * 다시 발행되지만(at-least-once), 소비측 {@code inbox_event} 기준 중복 실행 방지가 이 재전달을
 * 안전하게 만든다 — CDC 엔진이 오프셋을 커밋하지 않고 재시작 시 처음부터 다시 읽던 것과 같은
 * 안전망이다.</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxPollingScheduler {

    private static final int BATCH_SIZE = 200;

    private final OutboxEventRepository outboxEventRepository;
    private final RabbitTemplate rabbitTemplate;

    @Scheduled(cron = "*/30 * * * * *")
    @Transactional
    public void runOutboxPollingJob() {
        List<OutboxEvent> unpublished = outboxEventRepository
                .findByPublishedAtIsNullOrderByIdAsc(PageRequest.of(0, BATCH_SIZE));
        if (unpublished.isEmpty()) {
            return;
        }

        log.info("[OutboxPollingBatch] 시작 — {}건 발행 예정", unpublished.size());
        try {
            for (OutboxEvent event : unpublished) {
                // 이벤트 id·타입을 헤더에도 싣는다 — DLQ 소비(RabbitMqManager.recordFailedMessage)가 본문 역직렬화 없이
                // inbox 행을 찾게 하기 위해서다. 본문을 해석할 수 없는 메시지도 DLQ에서 FAILED로 확정할 수 있다.
                rabbitTemplate.convertAndSend(
                        MqConstants.OUTBOX_EVENT_EXCHANGE,
                        MqConstants.outboxQueueName(event.getEventType()),
                        new OutboxCdcMessage(event.getEventId(), event.getEventType(), event.getPayload(), event.getOccurredAt()),
                        message -> {
                            message.getMessageProperties().setHeader(MqConstants.BIZ_ID_HEADER, event.getEventId().toString());
                            message.getMessageProperties().setHeader(MqConstants.EVENT_TYPE_HEADER, event.getEventType().name());
                            return message;
                        });
                event.markPublished();
            }
        } catch (Exception e) {
            log.error("[OutboxPollingBatch] 배치 실행 실패 - reason: {}", e.getMessage(), e);
            throw e;
        }
        log.info("[OutboxPollingBatch] 완료 — {}건 발행", unpublished.size());
    }
}

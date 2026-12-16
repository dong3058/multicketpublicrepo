package com.yeogong.demo.outbox.cdc;

// 임시(task.md, fix/cdcToDataPollingTemp 1번) — 이 CDC(Debezium) 엔진 전체를 주석 처리하고, 대신
// OutboxPollingScheduler(같은 패키지)가 30초마다 outbox_event 테이블을 직접 폴링해 RabbitMQ로
// 발행한다(Batch Job/Step 없이 @Transactional 메서드 하나). 아래 클래스 코드/관련 cdc.*
// 환경변수(application-dev.yaml, docker-compose.yml)는 지우지 않고 그대로 남겨뒀다 — 되돌릴 때는
// 이 주석을 풀고 OutboxPollingScheduler와 OutboxEvent.publishedAt(및 관련 마이그레이션 064)만
// 정리하면 된다. 자세한 배경은 docs/OUTBOX_CDC_FLOW_DEV.md, TODO.md 참고.
//
// import com.fasterxml.jackson.databind.JsonNode;
// import com.fasterxml.jackson.databind.ObjectMapper;
// import com.yeogong.demo.config.MqConstants;
// import io.debezium.engine.ChangeEvent;
// import io.debezium.engine.DebeziumEngine;
// import io.debezium.engine.format.Json;
// import jakarta.annotation.PostConstruct;
// import jakarta.annotation.PreDestroy;
// import lombok.extern.slf4j.Slf4j;
// import org.springframework.amqp.rabbit.core.RabbitTemplate;
// import org.springframework.beans.factory.annotation.Value;
// import org.springframework.context.annotation.Profile;
// import org.springframework.stereotype.Component;
//
// import java.io.IOException;
// import java.time.Instant;
// import java.time.LocalDateTime;
// import java.time.ZoneId;
// import java.util.Properties;
// import java.util.UUID;
// import java.util.concurrent.ExecutorService;
// import java.util.concurrent.Executors;
// import java.util.concurrent.ScheduledExecutorService;
// import java.util.concurrent.TimeUnit;
// import java.util.concurrent.atomic.AtomicBoolean;
//
// /**
//  * outbox_event 테이블의 WAL(logical decoding, pgoutput)을 Debezium embedded engine으로 직접
//  * 구독해 RabbitMQ({@code outboxEventQueue})로 발행한다. 별도의 Kafka/Debezium 서버 없이 이
//  * 애플리케이션 프로세스 안에서 단일 스레드로 돈다.
//  *
//  * <p><b>왜 test 프로파일에서 뺐는가:</b> 로컬 test DB(application-test.yaml, 이 저장소엔 커밋되지
//  * 않음)는 {@code wal_level=logical}이 설정돼 있지 않고, 이 흐름 자체가 자동화 테스트 대상도 아니다
//  * (docs/OUTBOX_CDC_FLOW_DEV.md 참고 — change event → {@link OutboxCdcMessage} 매핑 로직만
//  * 순수 함수로 분리해 단위 테스트하고, 나머지는 수동 검증 절차로 문서화했다).</p>
//  *
//  * <p><b>운영 DB(Supabase, 추후 다른 클라우드 Postgres로 이전 가능) 쪽에 미리 필요한 1회성 수동
//  * 설정</b>(코드로 자동화 불가 — REPLICATION 권한이 필요해 일반 마이그레이션 계정 권한 밖이다)은
//  * docs/OUTBOX_CDC_FLOW_DEV.md에 명시돼 있다: REPLICATION 권한이 있는 전용 role 생성,
//  * {@code CREATE PUBLICATION outbox_cdc_publication FOR TABLE outbox_event} 실행. DB 프로바이더를
//  * 옮기면 새 인스턴스에서 이 설정을 다시 해야 한다.</p>
//  *
//  * <p>오프셋은 {@code cdc.offset.storage-file-path} 경로의 파일에 저장한다 — 이 경로는
//  * docker-compose.yml에서 named volume으로 마운트되어 배포 간(단순 재시작, 볼륨은 유지됨) 살아남는다.
//  * 커밋된 오프셋보다 진행이 늦게 반영될 수 있으므로(offset.flush.interval.ms), RabbitMQ 발행이
//  * 실패하면(handleChangeEvent가 예외를 던지면) 엔진이 멈추고 재시작 시 마지막으로 커밋된 지점부터
//  * 다시 읽는다 — at-least-once. inbox_event 쪽의 이벤트 id 기준 중복 실행 방지가 그 재전달을
//  * 안전하게 만든다.</p>
//  */
// @Component
// @Profile("!test")
// @Slf4j
// public class OutboxCdcEngine {
//
//     @Value("${cdc.enabled:true}")
//     private boolean enabled;
//
//     @Value("${cdc.database.host}")
//     private String databaseHost;
//
//     @Value("${cdc.database.port}")
//     private String databasePort;
//
//     @Value("${cdc.database.name}")
//     private String databaseName;
//
//     @Value("${cdc.database.username}")
//     private String databaseUsername;
//
//     @Value("${cdc.database.password}")
//     private String databasePassword;
//
//     @Value("${cdc.offset.storage-file-path}")
//     private String offsetStorageFilePath;
//
//     private final RabbitTemplate rabbitTemplate;
//     private final ObjectMapper objectMapper;
//
//     private ScheduledExecutorService supervisor;
//     private ExecutorService engineExecutor;
//     private DebeziumEngine<ChangeEvent<String, String>> engine;
//     private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
//
//     public OutboxCdcEngine(RabbitTemplate rabbitTemplate, ObjectMapper objectMapper) {
//         this.rabbitTemplate = rabbitTemplate;
//         this.objectMapper = objectMapper;
//     }
//
//     @PostConstruct
//     public void start() {
//         if (!enabled) {
//             log.info("cdc.enabled=false — outbox CDC 엔진을 시작하지 않습니다.");
//             return;
//         }
//         supervisor = Executors.newSingleThreadScheduledExecutor(r -> {
//             Thread t = new Thread(r, "outbox-cdc-supervisor");
//             t.setDaemon(true);
//             return t;
//         });
//         // 엔진을 실행할 스레드는 여기서 한 번만 만들어 재시작 때마다 재사용한다 — startEngine()
//         // 안에서 매번 새 ExecutorService를 만들면, 이전 executor를 한 번도 shutdown하지 않고
//         // 버리게 되어(재시작이 반복될수록) idle 스레드가 계속 쌓이는 누수가 생긴다.
//         engineExecutor = Executors.newSingleThreadExecutor(r -> {
//             Thread t = new Thread(r, "outbox-cdc-engine");
//             t.setDaemon(true);
//             return t;
//         });
//         startEngine();
//     }
//
//     // RabbitMQ 발행 실패 등으로 엔진이 비정상 종료되면(handleCompletion의 success=false) 5초 후
//     // 새 엔진으로 재시작한다 — 오프셋은 마지막 커밋 지점부터 이어지므로 놓친 구간 없이 재개된다.
//     // DebeziumEngine 인스턴스 자체는 close() 이후 재사용할 수 없어 재시작마다 새로 만들지만,
//     // 그걸 실행하는 engineExecutor는 start()에서 만든 것 하나를 계속 재사용한다 — 이 메서드이
//     // (재시작 케이스에서는) engineExecutor의 워커 스레드 안에서 호출되더라도, execute()는 새
//     // 작업을 큐에 넣기만 할 뿐이라 현재 실행 중인 run()이 끝난 뒤 그 다음 작업으로 자연스럽게
//     // 이어져 안전하다.
//     private void startEngine() {
//         if (shuttingDown.get()) return;
//
//         engine = DebeziumEngine.create(Json.class)
//                 .using(buildConnectorProperties())
//                 .notifying(this::handleChangeEvent)
//                 .using((success, message, error) -> {
//                     if (!success) {
//                         log.error("outbox CDC 엔진 비정상 종료 - {}", message, error);
//                     }
//                     if (!shuttingDown.get()) {
//                         supervisor.schedule(this::startEngine, 5, TimeUnit.SECONDS);
//                     }
//                 })
//                 .build();
//         engineExecutor.execute(engine);
//         log.info("outbox CDC 엔진 시작");
//     }
//
//     @PreDestroy
//     public void stop() throws IOException {
//         shuttingDown.set(true);
//         if (supervisor != null) {
//             supervisor.shutdownNow();
//         }
//         if (engine != null) {
//             engine.close();
//         }
//         if (engineExecutor != null) {
//             engineExecutor.shutdown();
//         }
//     }
//
//     private Properties buildConnectorProperties() {
//         Properties props = new Properties();
//         props.setProperty("name", "outbox-cdc-connector");
//         props.setProperty("connector.class", "io.debezium.connector.postgresql.PostgresConnector");
//
//         props.setProperty("offset.storage", "org.apache.kafka.connect.storage.FileOffsetBackingStore");
//         props.setProperty("offset.storage.file.filename", offsetStorageFilePath);
//         props.setProperty("offset.flush.interval.ms", "10000");
//
//         props.setProperty("database.hostname", databaseHost);
//         props.setProperty("database.port", databasePort);
//         props.setProperty("database.user", databaseUsername);
//         props.setProperty("database.password", databasePassword);
//         props.setProperty("database.dbname", databaseName);
//         props.setProperty("topic.prefix", "multicket-outbox");
//
//         // pgoutput은 Postgres 10+ 표준 내장 로지컬 디코딩 플러그인이다 — wal2json 같은 별도
//         // 익스텐션 설치가 필요 없어 나중에 DB 프로바이더를 옮기더라도(Supabase → 다른 클라우드
//         // Postgres) 그대로 이식된다. slot/publication 이름도 자체 지정해 특정 프로바이더의
//         // 내장 기능(예: Supabase의 supabase_realtime publication)에 기대지 않는다.
//         props.setProperty("plugin.name", "pgoutput");
//         props.setProperty("slot.name", "outbox_cdc_slot");
//         props.setProperty("publication.name", "outbox_cdc_publication");
//         props.setProperty("publication.autocreate.mode", "filtered");
//         props.setProperty("table.include.list", "public.outbox_event");
//
//         // outbox_event는 큐 성격의 테이블이라 기존 row를 백필할 필요가 없다 — 연결 시점 이후
//         // 새로 커밋되는 row만 스트리밍한다(초기 풀스캔 없음).
//         props.setProperty("snapshot.mode", "no_data");
//
//         // TIMESTAMP 컬럼을 항상 epoch millis(Long)로 직렬화하게 고정한다 — 기본값(adaptive)은
//         // 컬럼의 선언 정밀도에 따라 milli/micro 단위가 갈려 파싱이 불안정해진다.
//         props.setProperty("time.precision.mode", "connect");
//
//         props.setProperty("key.converter.schemas.enable", "false");
//         props.setProperty("value.converter.schemas.enable", "false");
//         return props;
//     }
//
//     // outbox_event는 애플리케이션이 INSERT만 하는 테이블이라(update/delete 없음) op="c" 외에는
//     // 방어적으로 무시한다. 여기서 예외가 나면(JSON 파싱 실패, RabbitMQ 발행 실패 등) 엔진이
//     // 멈추고 오프셋이 커밋되지 않는다 — 이 레코드를 조용히 건너뛰지 않고 재시작 시 다시 읽게
//     // 하기 위해 일부러 흡수하지 않는다.
//     private void handleChangeEvent(ChangeEvent<String, String> event) {
//         String value = event.value();
//         if (value == null) {
//             return; // tombstone 등 — outbox_event에서는 발생하지 않는다.
//         }
//
//         JsonNode root;
//         try {
//             root = objectMapper.readTree(value);
//         } catch (IOException e) {
//             throw new IllegalStateException("outbox CDC 이벤트 JSON 파싱 실패 - value: " + value, e);
//         }
//
//         String op = root.path("op").asText();
//         if (!"c".equals(op) && !"r".equals(op)) {
//             return;
//         }
//
//         JsonNode after = root.path("after");
//         UUID eventId = UUID.fromString(after.path("event_id").asText());
//         OutboxEventType eventType = OutboxEventType.valueOf(after.path("event_type").asText());
//         String payload = after.path("payload").asText();
//         LocalDateTime occurredAt = Instant.ofEpochMilli(after.path("occurred_at").asLong())
//                 .atZone(ZoneId.systemDefault())
//                 .toLocalDateTime();
//
//         rabbitTemplate.convertAndSend(
//                 MqConstants.OUTBOX_EVENT_EXCHANGE,
//                 MqConstants.outboxQueueName(eventType),
//                 new OutboxCdcMessage(eventId, eventType, payload, occurredAt));
//     }
// }

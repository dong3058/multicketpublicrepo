# Spring Batch 5

## 구조 (모든 배치 공통)
- 위치: `app/.../<도메인>/batch/` — `*BatchConfig`(Job·Step), `*Partitioner`, `*Scheduler`(`@Scheduled` → `JobLauncher`), `*SkipListener`.
- Manager Step(`partitioner` + `gridSize` + `taskExecutor(batchPartitionThread)`) → Worker Step(chunk). 공연·주문 하나의 실패가 전체를 롤백하지 않게 한다.
- Worker는 `faultTolerant().skipLimit(n).skip(도메인 예외)`, 건별 실패는 `*SkipListener`(`AbstractIdSkipListener`)가 기록.
- 파티션 스레드: `ThreadConfig.batchPartitionThread`(core 4, max 20, queue 0).
- `spring.batch.job.enabled: false`, 메타 스키마 자동 생성 안 함 — Job은 스케줄러가 직접 실행한다.

## 이렇게 쓴다
- 스케줄러는 `runId`(현재 시각 등)로 매번 고유한 `JobParameters`를 만든다.
- 기준 시각(cutoff, now)은 `JobExecutionListener.beforeJob()`에서 계산해 ExecutionContext에 넣고, **이미 값이 있으면 재계산하지 않는다**(`JobOperator#restart` 안전). 예: `PendingOrderBatchConfig`의 `context.containsKey("cutoff")`.
- 값은 `@JobScope`/`@StepScope` 빈에서 `#{jobExecutionContext['...']}`로 주입.
- Writer는 대량이면 `JdbcTemplate.batchUpdate`(`jdbc-bulk.md`).
- 30초 주기처럼 가볍고 나눌 대상이 없는 작업은 Job 없이 `@Transactional` 메서드 하나로 둔다(`OutboxPollingScheduler`) — 메타데이터만 쌓이기 때문.

## 하지 않는 것
- 단일 tasklet에 전체 처리를 몰아넣지 않는다.
- 재시작 가드 없는 `now()` 계산을 `beforeJob()`에 새로 넣지 않는다.

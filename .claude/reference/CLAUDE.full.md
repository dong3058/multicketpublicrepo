# CLAUDE.md

이 저장소에서 작업할 때 Claude Code에게 주는 가이드입니다. 영역별 상세 흐름은 `docs/`에 있고, 해당 영역을 건드리기 전에 표의 문서를 먼저 읽습니다.

## 프로젝트

"mulTicket" 공연 티켓팅 백엔드. Spring Boot 3.4 / Java 21, Gradle 루트 `demo`, 패키지 루트 `com.yeogong.demo`.
사용자는 관객·창작자(공연 등록·정산하는 주최자) 두 종류, 관리자 콘솔 API, 국내(KOPIS)·해외(Ticketmaster) 공연 목록 포함.

## 언어 규칙

- 모든 설명, 요약, 커밋 메시지, 코드 리뷰 코멘트는 한국어로만 작성한다.
- 영어 혼용 금지 (단, 코드/변수명/라이브러리명/고유명사는 예외).
- 한자 사용 금지, 순한글 또는 한글 표기 사용.

## 명령어

```bash
./gradlew build                                   # 전체 빌드 (테스트 포함)
./gradlew test                                    # 전체 테스트 실행
./gradlew :app:test --tests "com.yeogong.demo.ticket.service.TicketPurchaseConsistencyTest"
./gradlew :app:test --tests "*.OrderStatusTransitionServiceTest.someMethod"
./gradlew :app:bootJar                            # 실행 jar (app/build/libs)
./gradlew clean                                   # QueryDSL·redis-om이 생성한 소스도 함께 삭제됨 (모듈 build.gradle 참고)
```

- 테스트는 전부 `app` 모듈에 있다. 특정 테스트는 `:app:test --tests`로 돌린다(다른 모듈은 "No tests found"로 실패).
- 테스트는 `test` 프로파일: `localhost`의 Postgres/Redis/RabbitMQ, `ddl-auto: create-drop`, `liquibase.enabled: false`(스키마는 Hibernate가 생성). 부속 서비스는 `docker-compose.yml`.
- `dev` 프로파일(`application-dev.yaml`)은 배포 컨테이너용, 전부 환경변수 기반.
- `Q*` 클래스(`domain/src/main/generated`)·redis-om 메타모델(`infra/src/main/generated`)로 이동이 안 되면 먼저 빌드한다.

## 브랜치 / 배포

- 작업 브랜치는 `dev`로 PR. `master`는 프로덕션 전용.
- `deploy.yml`: `dev` 푸시마다 dev 서버 배포. `productdeploy.yml`: `dev` → `master` PR 병합 시 OCI(arm64) 배포. 다른 브랜치로 master에 반영하면 자동 배포가 건너뛰어지므로 Actions에서 수동 실행.
- dev → master PR은 일반 병합(merge commit)으로 한다. master에 #277 되돌림 이력이 있어 2026-11-06 릴리즈를 `release/v1.0.0`(`-s ours` 병합)으로 이었기 때문이다.
- CI에 테스트/린트 게이트 없음. 테스트는 로컬 Gradle로만.

## 모듈 구조

```
app ──▶ domain, infra        실행: 컨트롤러·웹훅·보안 설정, 배치·스케줄러·Runner (bootJar 1개, 사용자/창작자/관리자 API 모두)
infra ──▶ domain             인프라: Spring·DB 밖의 외부 연결(Redis, RabbitMQ, Debezium, R2/S3, PortOne·이니시스, 메일, FCM, Slack, 외부 API, 소셜 로그인)
domain ──▶ common            도메인: 엔티티·저장소·서비스·상태 머신·outbox 발행, Liquibase changelog, port 인터페이스
common ──▶ (없음)            공통: 기반 예외·GlobalExceptionHandler, 응답 형식, JWT 유틸, 어노테이션 정의, AopOrder
```

- 패키지명은 모듈과 무관하게 `com.yeogong.demo.*`라 같은 패키지가 여러 모듈에 나뉠 수 있다.
- domain은 외부 SDK를 의존하지 않는다. 외부 연결은 `<도메인>/port`에 인터페이스를 두고 infra가 구현한다(구현 빈은 하나만).
- 코드 작성 세부 규칙(포트/어댑터, 엔티티 vs 서비스 로직)은 `code-writing` 스킬을 따른다.

## 영역별 필수 규칙과 문서

| 영역 | 꼭 지킬 것 | 문서 |
|---|---|---|
| 상태 머신 | `MemberStatus`/`TicketOrderStatus`/`InquiryStatus` 변경은 `*StatusTransitionService`로만. Order는 `assertTransition()`으로 검증만 하고 실제 변경·부수효과는 `Order` 도메인 메서드에 있다. 가입/주문 생성 시 초기 상태는 FSM 밖 | `docs/MEMBER_STATUS_FSM.md`, `docs/ORDER_STATUS_FSM.md`, `docs/INQUIRY_STATUS_FSM.md` |
| 결제 (PortOne) | 유료: PENDING → 결제 → SUCCESS/FAIL, 무료·100% 할인은 즉시 확정. 재고는 회차별 `@DistributedLock`. 환불 비율·웹훅 순서 뒤바뀜 재조정은 문서 확인 필수 | `docs/TICKET_PURCHASE_FLOW_DEV.md` |
| 정산 | row 생성은 자동(매일 자정 배치). 지급요청은 관리자 수동 트리거 → `SETTLEMENT_TRANSFER` outbox → 이니시스 지급요청. REQUESTED가 마지막 추적 상태. PortOne 수기 이체는 안 씀 | `docs/SETTLEMENT_FLOW.md` |
| Outbox / CDC | 모든 RabbitMQ 발행은 `OutboxEventPublisher` → `outbox_event` → Debezium CDC → `outboxEventQueue` 하나로. `@TransactionalEventListener`나 트랜잭션 안 외부 API 동기 호출을 새로 만들지 않는다(응답에 결과가 필요한 호출은 예외). 실패 이벤트는 `inbox_event`(FAILED). 단, R2 업로드 완료 웹훅(`R2WebhookController`)은 짝을 이루는 DB 변경이 없어 outbox를 거치지 않고 `r2.uploadVerification` 큐에 직접 발행하며, outbox의 커밋 보장 대신 브로커 publisher confirm으로 발행 실패를 즉시 호출자에게 알린다 | `docs/OUTBOX_CDC_FLOW_DEV.md` |
| 공연 시즌 / 오픈런 | `Performance` → `PerformanceSeason` → (`TicketDate`·`TicketInfo`·`Discount`). 세 엔티티 모두 `performance_id`를 따로 두지 않고 `season_id`만 가진다 — 공연은 `season.getPerformance()`를 거쳐 찾는다(새 `performance_id` 컬럼·필드를 되살리지 않는다). 트랜잭션 없이 읽는 경로(예: `TicketOrderTransactionService`)에서 쓰려면 리포지토리가 `season`을 `@EntityGraph`나 `JOIN FETCH`로 함께 읽어야 `LazyInitializationException`이 나지 않는다. 활성 시즌 값을 `Performance`에 비정규화하고 매일 00:30 `PerformanceSeasonSyncScheduler`와 상세 조회 불일치 감지가 갱신한다. 일반·오픈런 모두 회차를 직접 지정하고, 예매 가능 일자가 지난 시즌은 티켓 값을 바꿀 수 없다. 수정은 `seasonId`로 대상 시즌을 고르고, 없으면 오픈런만 새 시즌을 만든다. 옛 `*Change` 예약·홀수달 배치는 제거됐다 | `docs/PERFORMANCE_FLOW.md` §2·§4 |
| 배치 | 파티셔닝된 Manager/Worker 구조. `beforeJob()`에서 현재 시각을 계산하면 재시작 시 재계산하지 않는 가드를 둔다 | `.claude/skills/domain-rules/SKILL.md` |
| 파일 업로드 | presigned PUT 발급만, 완료 확인은 R2 Worker 웹훅(`R2WebhookController`) → outbox. 문서에 있는 SQS 코드를 확인 없이 되살리지 않는다 | `docs/SQS_TO_R2_WEBHOOK_MIGRATION_REMOVED_CODE.md` |
| 인증 | 비화이트리스트 창작자를 PENDING + 관리자 승인으로 보내는 분기는 `MemberService.create`에 주석 처리된 채 남아있다(현재는 예외적으로 전부 즉시 COMPLETE, 의도적 보류 — 복원 시 해당 주석만 해제). 5회 실패 시 동결. `JwtAuthFilter`가 `COMPLETE` 아닌 회원을 막는 것을 다른 모듈이 안전성 근거로 쓴다 | `docs/LOGIN_FLOW_DEV.md` |
| AOP | 창작자 공연/티켓 변경 엔드포인트는 `@IsWriter` 필요 여부 확인(누락 버그 이력). 새 애스펙트는 `AopOrder` 값으로 `@Order`, `HIGHEST_PRECEDENCE` 금지 | `docs/PERFORMANCE_FLOW.md` |
| 스키마 | Liquibase `db/changelog/changes/*.sql`은 `dev`에서만 적용. `erdcloud-schema.sql`은 참고용 덤프 | — |

## 작업 시 참고사항

- 이상해 보이는 코드(주석 처리된 `@Scheduled` 등)는 주변 주석을 먼저 읽어 의도적으로 미룬 것인지 확인한다.
- `task.md`: 이번 브랜치의 작업 목록(이슈 트래커 대신). `.claude/hooks/inject-task.ps1`이 요청마다 컨텍스트에 붙인다.
- `docs/`는 개발자 전용. `*_GUIDE.md`·`*.mmd`는 만들지 않는다. 흐름은 `*_DEV.md`/`*_FLOW.md`에 세로 흐름도로, 설계 이유는 코드 주석에 둔다. 규칙은 `.claude/skills/docs-writing/SKILL.md`.

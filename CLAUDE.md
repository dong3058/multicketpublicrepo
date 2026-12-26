# CLAUDE.md

Claude Code 저장소 가이드. 영역 작업 전 아래 표 `docs/` 문서 먼저 읽기. 압축 전 원문: `.claude/reference/CLAUDE.full.md`(자동 로드 X).

## 프로젝트

"mulTicket" 공연 티켓팅 백엔드. Spring Boot 3.4 / Java 21, Gradle 루트 `demo`, 패키지 루트 `com.yeogong.demo`.
사용자: 관객·창작자(공연 등록·정산 주최자). 관리자 콘솔 API, 국내(KOPIS)·해외(Ticketmaster) 공연 목록 포함.

## 언어 규칙

- 설명·요약·커밋 메시지·리뷰 코멘트 전부 한국어.
- 영어 혼용 금지(코드/변수명/라이브러리명/고유명사 예외).
- 한자 금지, 순한글/한글 표기.

## 명령어

```bash
./gradlew build                                   # 전체 빌드 (테스트 포함)
./gradlew test                                    # 전체 테스트 실행
./gradlew :app:test --tests "com.yeogong.demo.ticket.service.TicketPurchaseConsistencyTest"
./gradlew :app:test --tests "*.OrderStatusTransitionServiceTest.someMethod"
./gradlew :app:bootJar                            # 실행 jar (app/build/libs)
./gradlew clean                                   # QueryDSL·redis-om이 생성한 소스도 함께 삭제됨 (모듈 build.gradle 참고)
```

- 테스트 전부 `app` 모듈. 특정 테스트 `:app:test --tests`(다른 모듈 "No tests found" 실패).
- `test` 프로파일: `localhost` Postgres/Redis/RabbitMQ, `ddl-auto: create-drop`, `liquibase.enabled: false`(스키마 Hibernate 생성). 부속 서비스 `docker-compose.yml`.
- `dev` 프로파일(`application-dev.yaml`): 배포 컨테이너용, 전부 환경변수.
- `Q*` 클래스(`domain/src/main/generated`)·redis-om 메타모델(`infra/src/main/generated`) 이동 안 되면 빌드 먼저.

## 브랜치 / 배포

- 작업 브랜치 → `dev` PR. `master` 프로덕션 전용.
- `deploy.yml`: `dev` 푸시마다 dev 서버 배포. `productdeploy.yml`: `dev` → `master` PR 병합 시 OCI(arm64) 배포. 다른 브랜치로 master 반영 시 자동 배포 X, Actions 수동 실행.
- dev → master PR 일반 병합(merge commit). 이유: master에 #277 되돌림 이력, 2026-11-06 릴리즈를 `release/v1.0.0`(`-s ours` 병합)으로 이음.
- CI 테스트/린트 게이트 없음. 테스트 로컬 Gradle만.

## 모듈 구조

```
app ──▶ domain, infra        실행: 컨트롤러·웹훅·보안 설정, 배치·스케줄러·Runner (bootJar 1개, 사용자/창작자/관리자 API 모두)
infra ──▶ domain             인프라: Spring·DB 밖의 외부 연결(Redis, RabbitMQ, Debezium, R2/S3, PortOne·이니시스, 메일, FCM, Slack, 외부 API, 소셜 로그인)
domain ──▶ common            도메인: 엔티티·저장소·서비스·상태 머신·outbox 발행, Liquibase changelog, port 인터페이스
common ──▶ (없음)            공통: 기반 예외·GlobalExceptionHandler, 응답 형식, JWT 유틸, 어노테이션 정의, AopOrder
```

- 패키지명 모듈 무관 `com.yeogong.demo.*`, 같은 패키지 여러 모듈 분산.
- domain 외부 SDK 의존 금지. 외부 연결 = `<도메인>/port` 인터페이스 + infra 구현(구현 빈 하나).
- 코드 작성 세부 규칙(포트/어댑터, 엔티티 vs 서비스 로직) → `code-writing` 스킬.

## 영역별 필수 규칙과 문서

| 영역 | 꼭 지킬 것 | 문서 |
|---|---|---|
| 상태 머신 | `MemberStatus`/`TicketOrderStatus`/`InquiryStatus` 변경은 `*StatusTransitionService`로만. Order는 `assertTransition()` 검증만, 실제 변경·부수효과는 `Order` 도메인 메서드. 가입/주문 생성 초기 상태는 FSM 밖 | `docs/MEMBER_STATUS_FSM.md`, `docs/ORDER_STATUS_FSM.md`, `docs/INQUIRY_STATUS_FSM.md` |
| 결제 (PortOne) | 유료: PENDING → 결제 → SUCCESS/FAIL, 무료·100% 할인은 즉시 확정. 재고는 회차별 `@DistributedLock`. 환불 비율·웹훅 순서 뒤바뀜 재조정은 문서 확인 필수 | `docs/TICKET_PURCHASE_FLOW_DEV.md` |
| 정산 | row 생성 자동(매일 자정 배치, 일반·오픈런·시즌 구분 없이 지났고 `ticket_date.settled_at`이 빈 회차 단위, 정산 예정일 = 회차일 + 영업일 7일, KOPIS 제외·공연 삭제 여부 무관). 지급요청은 관리자 수동 → `SETTLEMENT_TRANSFER` outbox → 이니시스 지급요청. REQUESTED가 마지막 추적 상태. PortOne 수기 이체 안 씀 | `docs/SETTLEMENT_FLOW.md` |
| Outbox / CDC | 모든 RabbitMQ 발행은 `OutboxEventPublisher` → `outbox_event` → Debezium CDC → `outboxEventQueue` 하나로. `@TransactionalEventListener`·트랜잭션 안 외부 API 동기 호출 신규 금지(응답에 결과 필요한 호출 예외). 실패 이벤트는 `inbox_event`(FAILED). 예외: R2 업로드 완료 웹훅(`R2WebhookController`)은 함께 커밋할 DB 변경이 없어 outbox 없이 `r2.uploadVerification` 큐로 직접 발행(publisher confirm으로 대체) | `docs/OUTBOX_CDC_FLOW_DEV.md` |
| 공연 시즌 / 오픈런 | `Performance` → `PerformanceSeason` → (`TicketDate`·`TicketInfo`·`Discount`). 세 엔티티 다 `performance_id`를 따로 두지 않고 `season_id`만 가진다 — 공연은 `season.getPerformance()` 경유(새 `performance_id` 컬럼·필드 부활 금지). 트랜잭션 없이 읽는 경로(예: `TicketOrderTransactionService`)에서 쓰려면 리포지토리가 `season`을 `@EntityGraph`/`JOIN FETCH`로 함께 읽어야 `LazyInitializationException`을 피한다. 활성 시즌 값을 `Performance`에 비정규화(`syncPerformanceSummary`, 매일 00:30 `PerformanceSeasonSyncScheduler`·상세 조회 불일치 감지로 갱신). 일반·오픈런 모두 회차 직접 지정, 예매 가능 일자 지난 시즌은 티켓 값 수정 불가. 수정은 `seasonId`로 대상 시즌, 없으면 오픈런만 새 시즌. 구매 가격·할인·재고 상한은 회차의 시즌 기준. 옛 `*Change` 예약·홀수달 배치는 제거됨 | `docs/PERFORMANCE_FLOW.md` §2·§4 |
| 연극제·축제 | 축제 공연 공연명 축제명+연도 키로 `festival_group` 묶음, KOPIS 수집 잡 마지막 단계 매일 재계산. 관리자 숨김·합치기 묶음 행에 남겨 재계산 뒤에도 유지 | `docs/FESTIVAL_GROUP_FLOW.md` |
| 배치 | 파티셔닝 Manager/Worker 구조. `beforeJob()`에서 현재 시각 계산 시 재시작 재계산 방지 가드 | `.claude/skills/domain-rules/SKILL.md` |
| 파일 업로드 | presigned PUT 발급만, 완료 확인은 R2 Worker 웹훅(`R2WebhookController`) → outbox. 문서의 SQS 코드 확인 없이 부활 금지 | `docs/SQS_TO_R2_WEBHOOK_MIGRATION_REMOVED_CODE.md` |
| 인증 | 비화이트리스트 창작자를 PENDING + 관리자 승인으로 보내는 분기는 `MemberService.create`에 주석 처리된 채 남아있음(현재는 예외적으로 전부 즉시 COMPLETE, 의도적 보류 — 복원 시 해당 주석만 해제). 5회 실패 시 동결. `JwtAuthFilter`의 `COMPLETE` 외 회원 차단을 다른 모듈이 안전성 근거로 씀 | `docs/LOGIN_FLOW_DEV.md` |
| AOP | 창작자 공연/티켓 변경 엔드포인트는 `@IsWriter` 필요 여부 확인(누락 버그 이력). 새 애스펙트는 `AopOrder` 값으로 `@Order`, `HIGHEST_PRECEDENCE` 금지 | `docs/PERFORMANCE_FLOW.md` |
| 스키마 | Liquibase `db/changelog/changes/*.sql`은 `dev`에서만 적용. `erdcloud-schema.sql`은 참고용 덤프 | — |

## 작업 시 참고사항

- 이상한 코드(주석 처리 `@Scheduled` 등)를 보면 먼저 주변 주석을 읽어 의도적 보류인지 확인.
- `task.md`: 현 브랜치 작업 목록(이슈 트래커 대체). `.claude/hooks/inject-task.ps1`이 요청마다 컨텍스트 주입.
- `docs/` 개발자 전용. `*_GUIDE.md`·`*.mmd` 금지. 흐름 = `*_DEV.md`/`*_FLOW.md` 세로 흐름도, 설계 이유 = 코드 주석. 규칙 `.claude/skills/docs-writing/SKILL.md`.
# mulTicket Backend

공연 예매·결제 플랫폼 **mulTicket**의 백엔드 서버입니다. Google Play와 App Store에 출시되어 운영 중인 서비스의 실제 코드입니다.

> 이 레포는 비공개 조직 레포(`MulTicketOrganization/backendRepository`)의 `dev` 브랜치 스냅샷을 공개용으로 옮긴 것입니다. 민감한 설정값은 모두 환경변수로 주입되며 레포에 포함되어 있지 않습니다.

<br>

## 주요 기능

| 영역 | 내용 |
| --- | --- |
| 공연 | 공연 등록·수정(v1/v2), 시즌·회차·티켓 종류·할인 관리, 오픈런 공연, 연극제·축제 묶음 |
| 예매·결제 | 좌석/티켓 예매, 구매 항목별 할인 적용(v3), PortOne V2 결제(KG이니시스), 결제 취소·환불, 웹훅 처리 |
| 정산 | 회차 종료 후 정산 생성, 지급요청·재시도·결과 정정, Spring Batch 기반 정산 배치 |
| 회원 | 소셜 로그인(Google · Kakao · Naver · Apple) + 발급처 토큰 검증, JWT 인증, 본인인증, 회원 상태 관리 |
| 검색 | 한글 자동완성(Redis Stack · RediSearch), 부분일치 검색(pg_trgm GIN 인덱스) |
| 알림 | FCM 푸시 알림, 알림 이력·읽음 처리, 공연 공지 |
| 외부 연동 | KOPIS 공연 데이터 수집·전송, 공휴일 API, Ticketmaster 해외 공연 |
| 운영 | 관리자 기능(배너·공지·신고·문의·차단), 점검 모드, 앱 버전 관리, 공연 공유 카드 |

<br>

## 기술 스택

- **Language / Framework**: Java 21, Spring Boot 3.4, Spring Security, Spring Data JPA, QueryDSL, Spring Batch, Spring Statemachine
- **Database**: PostgreSQL (Supabase), Liquibase
- **Cache / Lock / Search**: Redis Stack, Redisson, RediSearch, Caffeine
- **Messaging**: RabbitMQ, Outbox(Polling Publisher), Debezium Embedded (CDC, 현재 비활성)
- **Storage**: Cloudflare R2 (S3 호환)
- **External**: PortOne, Firebase Cloud Messaging, KOPIS Open API, Slack API
- **Resilience**: Resilience4j Circuit Breaker
- **Monitoring**: Prometheus, Grafana, Sentry, Spring Actuator
- **Infra / CI·CD**: OCI (Oracle Linux), Docker Compose, Nginx, GitHub Actions
- **Test**: JUnit 5, k6 (부하 테스트)

<br>

## 아키텍처

### 멀티 모듈 구조

```
app ──▶ domain, infra
infra ──▶ domain
domain, infra ──▶ common
```

| 모듈 | 역할 |
| --- | --- |
| `common` | 공통 예외, 암호화·JWT 유틸, Jackson 설정 |
| `domain` | 엔티티, 도메인 서비스, 포트(인터페이스), 상태 머신 |
| `infra` | 포트 구현체 — 결제·FCM·메일·R2·KOPIS 클라이언트, CDC, 보안 필터 |
| `app` | 컨트롤러, 배치 Job, 스케줄러, 애플리케이션 진입점 |

도메인은 포트로 외부 의존을 추상화하고, 실제 연동은 `infra`의 어댑터가 담당합니다.

### 이벤트 처리 — Outbox 패턴 (현재 Polling Publisher 적용)

```
Service (@Transactional)
   └─▶ outbox_event 테이블 INSERT (비즈니스 변경과 같은 트랜잭션)
          └─▶ OutboxPollingScheduler (30초 주기)
                 ├─ published_at IS NULL 인 row를 최대 200건 조회
                 ├─ RabbitMQ 발행 (biz-id · event-type 헤더 포함)
                 └─ published_at 기록
                        └─▶ Consumer (알림·FCM·Slack 등) ─ inbox_event로 중복 실행 방지
```

비즈니스 트랜잭션과 메시지 발행을 분리하기 위해 이벤트를 먼저 `outbox_event` 테이블에 기록하고, 별도 스케줄러가 이를 RabbitMQ로 전달합니다. 트랜잭션 안에서 외부 API를 직접 호출하지 않도록 경계를 정리했습니다.

- **현재 방식 — Polling Publisher**: `OutboxPollingScheduler`가 30초마다 미발행 row를 조회해 발행하고 `published_at`을 채웁니다. Spring Batch Job 없이 `@Transactional` 메서드 하나로 처리해, 짧은 주기로 실행해도 배치 메타데이터가 쌓이지 않게 했습니다.
- **전달 보장**: 발행 중 실패하면 트랜잭션이 롤백되어 다음 주기에 다시 발행합니다(at-least-once). 소비 측은 `inbox_event`로 같은 이벤트가 두 번 처리되지 않게 막고, 처리에 실패하거나 처리 도중 멈춘 이벤트는 매일 배치가 `FAILED`로 정리해 관리자 목록에 올립니다.
- **이전 방식 — CDC**: PostgreSQL WAL(logical replication)을 Debezium Embedded로 읽어 커밋 즉시 발행하는 `OutboxCdcEngine`을 구현해 운영했습니다. 지금은 비활성화돼 있지만 코드와 설정을 남겨 두어 다시 전환할 수 있습니다. 발행 측(`OutboxEventPublisher`)과 소비 측, 메시지 형식은 두 방식이 같습니다.

자세한 흐름은 [`docs/OUTBOX_CDC_FLOW_DEV.md`](docs/OUTBOX_CDC_FLOW_DEV.md)에 있습니다.

### 인프라

- 운영 서버: OCI 인스턴스 + Docker Compose (`app`, `redis`, `rabbitmq`, `prometheus`, `grafana`, `redis-exporter`)
- DB: Supabase PostgreSQL, `sslmode=verify-full`로 인증서 검증
- 파일 스토리지: Cloudflare R2, presigned URL 업로드 후 서버 측 비동기 검증
- 비용을 최소화하는 방향으로 구성

<br>

## 주요 구현 포인트

- **동시성 제어**: Redisson 분산 락(WatchDog)으로 티켓 재고 동시 차감 방지, Redis 지연 큐로 미결제 예약 자동 만료
- **결제 안정성**: PortOne 웹훅 멱등 처리, Svix 서명 검증, 웹훅 순서 역전 감지 시 Outbox 경유 관리자 Slack 알림
- **상태 관리**: 주문·회원·문의 상태를 Spring Statemachine 기반 FSM으로 관리
- **개인정보 보호**: `AttributeConverter` 기반 AES-256 컬럼 암호화, HMAC-SHA256 해시 인덱스로 암호화된 값 검색
- **배치**: 장르별 파티셔닝을 적용한 KOPIS 수집 배치, 파티셔닝 기반 정산 배치
- **성능**: k6 단계별 부하 테스트(비회원 조회 → 회원 조회 → 구매)로 병목 API 탐지 후 쿼리·커넥션 풀 튜닝, 비로그인 조회 처리 한계를 초당 약 35건 → 약 272건(약 7.8배)으로 개선
- **성능 루프**(`k6/perf-loop/`): dev 배포 완료 웹훅을 받으면 에이전트가 k6 부하·요청당 SQL 수 테스트로 기준선과 비교하고, 실패하면 원인을 분석해 수정 PR을 자동으로 올림(최대 3회 재시도) — `ci-loop/`(CI 테스트 실패), `sentry-loop/`(런타임 에러)와 같은 구조
- **데이터 모델**: Postgres 실측(EXPLAIN ANALYZE)으로 이득이 없는 비정규화 컬럼은 제거하고, 조회 성능에 실제로 영향이 큰 비정규화만 남김(둘 다 근거는 측정값)
- **장애 대응**: Resilience4j 서킷 브레이커, Prometheus·Grafana 알림 → Slack 연동, Sentry 에러 추적

<br>

## 디렉터리 구성

```
.
├── common/ domain/ infra/ app/   # 멀티 모듈 소스
├── docs/                         # 기능별 설계·흐름 문서
├── k6/                           # 부하 테스트 시나리오, k6/perf-loop/는 성능 루프(아래)
├── grafana/  prometheus.yml      # 모니터링 설정
├── ci-loop/  sentry-loop/        # CI 실패·Sentry 에러 웹훅 → 에이전트 자동 수정 실험
│                                   (k6/perf-loop/와 같은 구조 — 배포 완료 웹훅 → 성능 검증 → 자동 수정 PR)
├── .github/workflows/            # 테스트·dev 배포·운영 배포·DB 백업
├── docker-compose.yml
└── Dockerfile
```

<br>

## 문서

기능별 흐름과 설계 결정은 [`docs/`](docs)에 정리되어 있습니다.

- 결제·예매: [`TICKET_PURCHASE_FLOW_DEV.md`](docs/TICKET_PURCHASE_FLOW_DEV.md), [`ORDER_STATUS_FSM.md`](docs/ORDER_STATUS_FSM.md)
- 정산: [`SETTLEMENT_FLOW.md`](docs/SETTLEMENT_FLOW.md)
- 이벤트: [`OUTBOX_CDC_FLOW_DEV.md`](docs/OUTBOX_CDC_FLOW_DEV.md)
- 인증: [`LOGIN_FLOW_DEV.md`](docs/LOGIN_FLOW_DEV.md), [`MEMBER_STATUS_FSM.md`](docs/MEMBER_STATUS_FSM.md)
- 검색: [`PERFORMANCE_SEARCH_FLOW.md`](docs/PERFORMANCE_SEARCH_FLOW.md)
- 파일 업로드: [`S3_UPLOAD_FLOW_DEV.md`](docs/S3_UPLOAD_FLOW_DEV.md)

클라이언트에 영향을 주는 API 변경 사항은 [`CHANGELOG.md`](CHANGELOG.md)에 기록합니다.

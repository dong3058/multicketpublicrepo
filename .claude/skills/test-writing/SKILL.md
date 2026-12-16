---
name: test-writing
description: 테스트 작성 검사 기준 — mock과 실제 인프라(Postgres/Redis/RabbitMQ) 선택, 실행 전 인프라 확인, 프로파일. "테스트 작성", "테스트 추가", "테스트 수정", "write a test" 요청 시 사용.
---
## 검사 항목
- [BLOCKER] 테스트 방식이 검증 대상에 맞다
  - 통과: 단순 위임·필드 매핑 서비스만 Mockito 단위 테스트. 쿼리 조건·조인, 트랜잭션·락·동시성, 엔티티 상태 전이·부수효과, JSON·암호화 컬럼 왕복은 실제 Postgres. 애매하면 사용자에게 물음
- [BLOCKER] Redis·RabbitMQ가 관여하면 실제 인프라로 검증한다
  - 통과: `RedisTemplate`·`RabbitTemplate`·`ConnectionFactory`를 mock으로 바꾸지 않음(큐 선언 배선만 보는 `RabbitMqManagerTest`는 예외)
- [BLOCKER] 실제 RabbitMQ 큐를 구독하는 전체 컨텍스트(`@SpringBootTest(classes = {DemoApplication.class, ...})`) 테스트는 `@DirtiesContext(classMode = AFTER_CLASS)`를 붙인다
  - 통과: `RabbitMqManager`뿐 아니라 개별 `@Configuration`이 `@PostConstruct`로 직접 띄우는 전용 소비 컨테이너(예: `UploadVerificationMqConfig`)도 포함해, 큐마다 `SimpleMessageListenerContainer`를 만들어 로컬 RabbitMQ(5672, 테스트 전체가 공유)에 바인딩하므로, `@MockBean`/`@SpyBean` 조합이 달라 별도 컨텍스트로 캐시되는 두 전체 컨텍스트 테스트가 같은 큐 이름을 구독하면 메시지를 서로 가로챈다(경쟁 소비자). 그러면 한쪽 테스트의 mock·spy가 호출되지 않거나(지켜보는 상태가 다른 컨텍스트에서 바뀜) 타임아웃이 난다. 전례: `OutboxDuplicateDeliveryIntegrationTest`, `PendingOrderQueueIntegrationTest`, `PendingOrderQueueDbIntegrationTest`(모두 `@DirtiesContext(AFTER_CLASS)`로 자기 컨텍스트를 닫음). 새 전체 컨텍스트 테스트를 추가할 때, 같은 큐를 구독하는 기존 전체 컨텍스트 테스트(예: `PaymentFlowIntegrationTest`) 중 `@DirtiesContext`가 없는 게 있으면 그쪽에도 같이 붙인다 — 자기 자신만 닫는 건 "그 클래스 뒤에" 도는 테스트만 보호하고, 이미 떠 있는 다른 컨텍스트의 간섭은 못 막는다
  - [BLOCKER] 그 큐의 소비 결과가 "어느 컨텍스트가 처리하든 같은 실제 DB에 같은 값을 쓴다"(outbox 큐들처럼 멱등·컨텍스트 무관)는 전제가 성립하는지 먼저 확인한다
    - 통과하지 않는 예: `UploadVerificationMqConfig`(`r2.uploadVerification`)의 소비 결과는 처리하는 컨텍스트의 `S3Client` mock 설정에 좌우된다 — 관련 없는 다른 캐시된 컨텍스트(그쪽은 `S3Client`가 실제 빈)가 메시지를 가로채면 실제 다운로드가 실패해 재시도를 소진하고 메시지가 폐기된다(`R2UploadVerificationQueueIntegrationTest`에서 실제로 CI에서 발생). `@DirtiesContext(AFTER_CLASS)`는 자기 컨텍스트만 닫을 뿐 이미 캐시된 다른 컨텍스트의 경쟁 소비자를 막지 못하므로, 이 경우 재시도로 해결되지 않는다(`defaultRequeueRejected=false`인 한도 소진형 재시도는 "포기하고 버림"이라 우리 컨텍스트로 되돌아오지 않는다)
    - 전제가 성립하지 않으면: 매번 새 식별자로 재발행해 기대 상태가 될 때까지 반복하는 식으로(브로커가 소비자에게 라운드로빈 분배하므로 몇 번 안에 우리 컨텍스트가 받게 됨) 결국 우리 컨텍스트가 처리하도록 만들거나, 그 결과를 전제하지 않는 방식(소비자 로직은 별도 Mockito 단위 테스트로, 통합 테스트는 와이어링만)으로 검증 범위를 나눈다
- [BLOCKER] 실제 DB 슬라이스가 인메모리 DB로 바뀌지 않는다
  - 통과: `@DataJpaTest` + `@AutoConfigureTestDatabase(replace = NONE)` + `@Import(JpaConfig.class)`
- [BLOCKER] 인프라 테스트 실행 전 포트를 확인했다
  - 통과: 5432/6379/5672가 열려 있음. 닫혀 있으면 원인 분석 없이 바로 사용자에게 알리고(PushNotification) 직접 띄우지 않음
- [BLOCKER] CLI 실행 시 `test` 프로파일을 명시했다
  - 통과: `SPRING_PROFILES_ACTIVE=test ./gradlew :app:test --tests ...` (기본값이 `dev`라 운영 설정을 읽음)
- [BLOCKER] Spring 컨텍스트를 띄우는 테스트(`@DataJpaTest`·`@WebMvcTest` 같은 슬라이스 포함)에는 `@ActiveProfiles("test")`를 붙인다
  - 통과: 빠뜨리면 `application.yaml`의 기본값 `spring.profiles.active: dev`로 뜨고, `application-dev.yaml`의 기본값 없는 환경변수 플레이스홀더(`${LIQUIBASE_DATABASE_URL}` 등)가 CI에서 안 풀려 컨텍스트 로딩이 `PlaceholderResolutionException`(`IllegalStateException`/`SpringBootCondition` 경유)으로 실패한다. 로컬에는 해당 환경변수가 이미 깔려 있어 통과해 보일 수 있어 CI에서만 드러난다. 전례: 커밋 4f2a06b(`OrderAdvanceRepositoryImplTest`, `MemberWithdrawalIntegrationTest`), 이번 라운드의 `S3RepositoryAdvanceVerificationTest`
- [WARN] 컨텍스트가 `PlaceholderResolutionException`으로 안 뜨면 먼저 `@ActiveProfiles("test")`가 있는지, 그다음 워크트리에 `application-test.yaml`이 있는지 확인했다(둘 다 흔한 원인이고, 후자는 gitignore 대상)
- [WARN] 새 워크트리·로컬 환경에 `application-test.yaml`을 새로 받아 적용할 때 `sentry.enabled: false`가 있는지 확인했다
  - 통과: 없으면 추가. 실제 운영 DSN이 박혀 있어(gitignore 대상이라 팀 공용으로 미리 꺼둘 수 없음) 끄지 않으면 테스트 중 발생하는 예외·로그가 실제 Sentry 프로젝트로 그대로 올라간다
- [WARN] 엔티티 로직을 검증하는 테스트가 엔티티를 `mock()`으로 쓰지 않는다
- [BLOCKER] 작성한 테스트를 실행해 결과를 확인했다
  - 통과: 대상 테스트가 전부 성공. 실패하면 테스트 결함인지 프로덕션 결함인지 판단해 보고(프로덕션 코드는 고치지 않음). 인프라가 꺼져 실행 못 한 테스트는 클래스명과 이유를 명시

## 참고 (해당 코드가 있을 때만 읽을 것)
- 슬라이스·통합 테스트 구성 → `.claude/reference/libs/spring-test.md`
- Mockito 스터빙·검증 → `.claude/reference/libs/mockito.md`

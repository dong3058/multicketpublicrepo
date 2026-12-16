# Spring Boot Test — 슬라이스·통합 테스트 구성

## 환경
- 테스트는 전부 `app` 모듈. 실행: `SPRING_PROFILES_ACTIVE=test ./gradlew :app:test --tests "..."`(기본 프로파일이 `dev`).
- `application-test.yaml`(gitignore): localhost Postgres 5432 `postgres/1234`, Redis 6379 `test`, RabbitMQ 5672 `guest/guest`, `ddl-auto: create-drop`, Liquibase 꺼짐. 없으면 다른 워크트리에서 복사.
- Postgres는 docker-compose에 없다(로컬 설치). Redis·RabbitMQ는 `docker-compose up -d redis rabbitmq`.

## 형태별 템플릿
- 쿼리·저장소: `@DataJpaTest` + `@ActiveProfiles("test")` + `@AutoConfigureTestDatabase(replace = NONE)` + `@Import(JpaConfig.class, ...)` — `OrderAdvanceRepositoryImplTest`, `SettlementJdbcRepositoryTest`.
  - `@ActiveProfiles("test")`를 빠뜨리면 기본 프로파일 `dev`로 떠서 `application-dev.yaml`의 기본값 없는 환경변수 플레이스홀더가 CI에서 안 풀려 `PlaceholderResolutionException`으로 컨텍스트가 안 뜬다(로컬은 그 환경변수가 이미 있어 통과해 보임). `@DataJpaTest` 슬라이스라도 예외 없음.
  - `Member`를 저장하면 `PhoneEncryptor`, `OAuthRefreshTokenEncryptor`도 `@Import`(static 인스턴스 홀더, 없으면 NPE). 키는 Base64 디코딩 후 정확히 32바이트.
  - 서비스를 `@Import`하면 그 서비스가 쓰는 adapter와 adapter가 감싸는 비-JPA 저장소(JDBC·QueryDSL)도 `@Import`하거나 포트를 mock 빈으로.
- Redis: `@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})` + `@ActiveProfiles("test")`, 무관한 무거운 빈(`@PostConstruct` 배치, JPA 저장소)만 `@MockBean` — `AutoCompleteRedisIntegrationTest`.
- 결제 흐름 통합: 외부(PortOne `PaymentGateway`, `PaymentWebhookVerifier`)만 `@MockBean` — `PaymentFlowIntegrationTest`.
- AOP 순서: 실제 프록시 체인으로 검증 — `AopOrderIntegrationTest`.
- 전용 RabbitMQ 소비 컨테이너를 직접 띄우는 `@Configuration`(`RabbitMqManager` 외에, `UploadVerificationMqConfig`처럼 `@PostConstruct`로 자체 `SimpleMessageListenerContainer`를 만드는 것) 검증: 그 큐의 소비 결과가 처리하는 컨텍스트의 mock 설정(예: 외부 클라이언트 mock)에 좌우되면, 다른 캐시된 전체 컨텍스트가 메시지를 가로채 실패시키고 폐기할 수 있다(`defaultRequeueRejected=false`형 재시도 소진은 우리 컨텍스트로 되돌아오지 않음). `@DirtiesContext(AFTER_CLASS)`로도 못 막으니, 매번 새 식별자로 재발행해 기대 상태까지 반복하는 식으로 라운드로빈 분배를 견뎌내게 하라 — `R2UploadVerificationQueueIntegrationTest`.

## 하지 않는 것
- `replace = NONE` 없이 `@DataJpaTest`(인메모리 DB로 바뀜).
- Redis·RabbitMQ 연동 로직 검증에 템플릿·커넥션 팩토리 mock.
- Spring 컨텍스트를 띄우는 테스트에 `@ActiveProfiles("test")` 생략(슬라이스 테스트 포함).

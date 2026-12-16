# Mockito — 단위 테스트

## 언제
- 저장소 위임·단순 매핑뿐인 서비스, 큐 선언 배선(`RabbitMqManagerTest`), 재시도 분기(`InboxEventServiceRetryTest`).

## 이렇게 쓴다
- `@ExtendWith(MockitoExtension.class)` + `@Mock` 포트 + `@InjectMocks` 서비스. 서비스가 주입받는 것은 저장소가 아니라 포트이므로 포트를 mock한다.
- 서비스를 `new`로 만드는 테스트는 생성자 인자를 포트 기준으로 맞춘다.
- 한 포트에 엔티티 타입만 다른 `save` 오버로드가 있으면 `save(any())`가 모호하다 → `any(Order.class)`처럼 타입 지정.
- `thenReturn(헬퍼())`에서 헬퍼가 안에서 `when()`을 부르면 `UnfinishedStubbingException` → 헬퍼 결과를 지역 변수로 먼저 받은 뒤 넘긴다.
- 검증은 반환값과 `verify`(호출 여부·횟수·인자)로.

## 하지 않는 것
- 엔티티를 `mock()`으로 만들어 엔티티 메서드 로직이 걸린 경로를 검증하지 않는다(새 메서드가 no-op이 됨). 실제 엔티티를 쓴다.
- 쿼리·트랜잭션·락·동시성은 mock으로 검증하지 않는다(`spring-test.md`).

---
name: code-writing
description: 프로덕션 코드 구조 검사 기준 — 멀티 모듈 의존 방향, 헥사고날(out port만), 엔티티와 서비스 로직 경계. 기능 추가·수정·리팩터링 또는 구조 리뷰 시 사용.
---
## 검사 항목
- [BLOCKER] 멀티 모듈 의존이 위에서 아래로만 흐른다
  - 통과: `app`(목표 `app-api`·`app-admin`)은 아무도 의존하지 않음 / `infra → domain`(port 구현) / `domain·infra → common` / `common`은 내부 모듈 의존 없음 / 실행 모듈끼리 의존 없음
- [BLOCKER] domain은 외부 SDK에 의존하지 않는다
  - 통과: `domain`에 SDK import 없음. 외부 연결은 `<도메인>/port` 인터페이스 + `infra` 구현, 구현 빈은 하나
- [BLOCKER] in port를 만들지 않는다
  - 통과: 컨트롤러가 서비스 구체 클래스를 바로 주입. `*UseCase` 같은 입력 포트 인터페이스 없음
- [BLOCKER] domain 서비스·애스펙트는 저장소 대신 out port를 주입받는다
  - 통과: 서비스·애스펙트에 `com.yeogong.demo.*.repository.*` import 0건. 새 포트 메서드마다 adapter 위임 구현이 있고, adapter에 안 쓰는 저장소 필드 없음
- [BLOCKER] JPA 엔티티와 도메인 객체를 분리하지 않는다
  - 통과: 같은 개념의 별도 도메인 모델·매퍼 클래스 없음
- [BLOCKER] 엔티티 자기 상태만으로 끝나는 판단·변경은 엔티티 메서드에 둔다
  - 통과: 서비스에 상태 비교·null 비교 분기가 새로 생기지 않음. 서비스에는 포트 조회가 필요한 검사, 부수효과 분기, 여러 애그리거트 조합, 트랜잭션·락 경계만 남음
- [BLOCKER] DTO와 도메인 객체 사이에 연결관계를 만들지 않는다
  - 통과: 엔티티가 DTO를 import하지 않음, DTO가 엔티티를 필드로 들고 있지 않음
- [BLOCKER] Jackson이 직렬화·역직렬화하는 타입에 필드 없는 파생 getter를 추가할 때는 `@JsonIgnore`를 붙인다
  - 통과: outbox/inbox payload record, 엔티티, Redis 캐시 대상 등에서 record 컴포넌트·필드에 대응하지 않는 `isXxx()`/`getXxx()` 메서드는 전부 `@JsonIgnore`.
    비워두면 직렬화 때 그 메서드가 여분 JSON 속성으로 끼어들고, 역직렬화 쪽(ObjectMapper 기본값 `FAIL_ON_UNKNOWN_PROPERTIES=true`)에서 `UnrecognizedPropertyException`으로 깨진다(outbox면 재시도 → DLQ로 유실)
  - 전례: `Member.isDeleted()`/`isFrozen()`/`acceptsOrderNotification()`(Redis JSON 왕복), outbox payload record의 판단용 메서드(예: `AlarmNotificationEvent.isComplete()`)
- [WARN] 엔티티 메서드로 옮길 때 기존 동작을 깨지 않는다
  - 통과: 예외 메시지 문구 그대로 / `Member` 파생 getter에 `@JsonIgnore`(Redis JSON 왕복) / 해당 경로 테스트가 엔티티를 `mock()`으로 쓰지 않음
- [WARN] 두 실행 모듈이 공유할 코드는 아래 모듈로 내린다
  - 통과: 비즈니스 로직은 `domain`, 외부 연결은 `infra`, 전역 유틸·필터는 `common`. 새 관리자 컨트롤러는 `admin` 패키지

## 참고 (해당 코드가 있을 때만 읽을 것)
- 저장소·포트/adapter 추가 → `.claude/reference/libs/jpa-query.md`
- QueryDSL 쿼리 → `.claude/reference/libs/querydsl.md`
- PortOne·이니시스 연동 포트 → `.claude/reference/libs/portone.md`
- Redis 연동 포트 → `.claude/reference/libs/redis.md`

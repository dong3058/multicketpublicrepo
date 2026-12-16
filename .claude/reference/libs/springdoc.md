# springdoc-openapi — API 경로와 Swagger 그룹

## 실제 호출 경로 계산
- 우리 패키지(`com.yeogong.demo`)의 `@RestController`에는 `ApiVersionPathConfig`가 `/api/v1`을 앞에 붙인다.
  - 최종 경로 = `/api/v1` + 클래스 `@RequestMapping` + 메서드 `@GetMapping`/`@PostMapping`/`@PutMapping`/`@PatchMapping`/`@DeleteMapping`(또는 `@RequestMapping(method=...)`)
- 접두사 제외(코드에 적힌 경로 그대로): `WebhookController`(PortOne), `R2WebhookController`(R2), `ShareController`(`/p/{id}`), v2 컨트롤러(`PerformanceV2Controller`, `CreatorV2Controller`, `AdminV2Controller`, `S3V2Controller` — `ApiVersionPathConfig.V2_CONTROLLERS`, 경로가 `/api/v2/...`로 시작).
- 새 v2 컨트롤러가 생겼는데 `V2_CONTROLLERS`에 없으면 `/api/v1/api/v2/...`가 되는 결함이다.

## Swagger 그룹·표기
- `SwaggerConfig`: `GroupedOpenApi` `v1`(`/api/v1/**`), `v2`(`/api/v2/**`). Swagger UI 상단 드롭다운으로 나뉜다.
- 화면의 묶음은 컨트롤러 `@Tag(name)`, 각 API 이름은 `@Operation(summary)`.
- 웹훅·공유 경로는 그룹 경로에 안 걸려 Swagger에 안 나올 수 있다 — PR에는 "Swagger 외" 로 따로 적는다.

## v2 분기 구현 (`api-versioning`에서 분기하기로 정한 경우)
1. v1 컨트롤러·DTO는 그대로 둔다(전역 `/api/v1`이 계속 붙음).
2. v2 전용 컨트롤러 `XxxV2Controller`를 만들고 `@RequestMapping("/api/v2/...")`으로 전체 경로를 직접 적는다.
3. `ApiVersionPathConfig.V2_CONTROLLERS`에 그 클래스를 추가한다 — 빠지면 `/api/v1/api/v2/...`가 된다.
4. 서비스·저장소 메서드는 v1과 공유하고, 응답을 조립하는 DTO만 새로 만든다(예: `PerformanceDetailV2`, `CreatorDashboardResponseV2`). 비즈니스 로직을 복제하지 않는다.
5. v1이 이미 breaking 변경을 먹은 상태였다면, 그 변경이 들어간 PR 병합 직전 커밋의 파일을 기준으로 v1 DTO를 되돌린다.
6. Swagger: `SwaggerConfig`의 `v2Api()`(`GroupedOpenApi.builder().group("v2").pathsToMatch("/api/v2/**")`)가 이미 있으므로 추가 설정은 없다. `@Tag`·`@Operation(summary)`는 v1과 같은 이름을 쓴다.

## 변경 판정 (PR·CHANGELOG용)
- 추가: 새 매핑 메서드 또는 새 컨트롤러.
- 삭제: 매핑 메서드·컨트롤러 삭제, 또는 경로 문자열 변경(옛 경로는 삭제, 새 경로는 추가로 본다).
- 수정: 경로는 같고 HTTP 메서드·파라미터(`@PathVariable`/`@RequestParam`/`@RequestBody`)·응답 타입이 바뀜, 또는 그 엔드포인트가 쓰는 요청·응답 DTO의 필드가 바뀜(DTO 사용처를 거슬러 찾는다).
- 서비스 내부만 바뀌고 계약이 같으면 클라이언트 관점의 API 변경이 아니다.

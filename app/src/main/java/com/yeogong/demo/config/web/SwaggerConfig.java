package com.yeogong.demo.config.web;

import com.yeogong.demo.security.filter.JwtAuthPathPolicy;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * SpringDoc OpenAPI 설정.
 *
 * <p>SecurityScheme만 등록하고 전역 SecurityRequirement는 추가하지 않는다.
 * 인증이 필요한 엔드포인트는 각 컨트롤러의 {@code @SecurityRequirement(name = "bearerAuth")}로 명시하며,
 * 선택적 인증(비로그인 접근 가능) 엔드포인트는 어노테이션을 생략하고 description에 안내를 남긴다.</p>
 *
 * <ul>
 *   <li>🔒 필수 인증 : Admin / Member(인증 필요 API) / Creator / Ticket / Order / S3</li>
 *   <li>🔓 선택적 인증 : Performance 조회 API (로그인 시 헤더 첨부 권장)</li>
 *   <li>🌐 인증 불필요 : Mail / Member 회원가입 / 로그아웃(Member/logout)</li>
 * </ul>
 *
 * <p>모든 응답은 {@code ApiResponseUtil}(필드 {@code msg}, {@code data}) 하나로 통일되어 있다 — 성공·실패
 * 모두 이 형태를 쓰며, 실패 시 {@code msg}에 사람이 읽을 메시지가, {@code data}에는 (있는 경우에만) 클라이언트가
 * 분기할 수 있는 기계 판독용 코드나 부가 정보가 담긴다(예: 로그인 실패의 {@code LoginFailureCode}, 계정 상태
 * 403의 {@code MemberStatus} 이름). 도메인별 4xx/5xx는 {@code GlobalExceptionHandler}가 예외 타입 하나당
 * 하나의 상태코드로 매핑해 던지며, 여기에 안 걸리는 나머지 {@code RuntimeException}은 전부 500 +
 * 고정 문구("서버 오류가 발생했습니다.")로 떨어진다(원인 메시지는 노출하지 않고 서버 로그/Sentry로만 남긴다).</p>
 *
 * <p>{@code bearerAuth}가 걸린 모든 엔드포인트는 {@code JwtAuthFilter}를 공통으로 거치므로,
 * 그 필터가 낼 수 있는 에러(400/401/403/428)를 {@link #jwtAuthErrorResponseCustomizer()}에서
 * 일괄적으로 문서에 병기한다. 각 컨트롤러에 개별 작성하지 않는 이유는, 필터 로직이 바뀌었을 때
 * 문서가 따로 놀지 않게 하기 위함이다({@link JwtAuthPathPolicy}를 필터와 공유).</p>
 */
@Configuration
public class SwaggerConfig {

    private static final String BEARER_AUTH = "bearerAuth";

    /**
     * API 버저닝(1.0.0 기준선) — "v1" 그룹은 {@code /api/v1} 하위 전체(1.0.0 베이스라인 계약을
     * 그대로 유지하는 엔드포인트 포함)를 보여준다.
     */
    @Bean
    public GroupedOpenApi v1Api() {
        return GroupedOpenApi.builder()
                .group("v1")
                .pathsToMatch("/api/v1/**")
                .build();
    }

    /**
     * "v2" 그룹 — 1.0.0 베이스라인 계약을 깨는 변경(필드명·JSON 구조가 바뀌는 것, api-versioning
     * 스킬 §1 참고)만 {@code /api/v2}로 분기해 모아둔다. v1에 있는 나머지 엔드포인트는 v2에
     * 중복으로 올라오지 않는다 — v2는 "전체 API의 다음 버전"이 아니라 "breaking 변경만 모은 그룹"이다.
     */
    @Bean
    public GroupedOpenApi v2Api() {
        return GroupedOpenApi.builder()
                .group("v2")
                .pathsToMatch("/api/v2/**")
                .build();
    }

    /** "v3" 그룹 — v2와 같은 방식으로, {@code /api/v3}로 분기한 breaking 변경만 모아둔다. */
    @Bean
    public GroupedOpenApi v3Api() {
        return GroupedOpenApi.builder()
                .group("v3")
                .pathsToMatch("/api/v3/**")
                .build();
    }

    @Bean
    public OpenAPI openAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("여공 API")
                        .description("""
                                여공 서비스 REST API 문서

                                ## 공통 응답 형식
                                모든 응답은 `{ "msg": string, "data": T | null }` 형태(ApiResponseUtil)로 내려온다. \
                                성공 시 data에 실제 결과가, 실패 시 msg에 사람이 읽을 에러 메시지가 담기고 data는 \
                                보통 null이지만 일부 에러는 클라이언트 분기용 코드/부가 정보를 data에 함께 싣는다 \
                                (예: 로그인 실패의 LoginFailureCode, 403 계정 상태의 MemberStatus 이름, \
                                428 본인인증 필요의 "IDENTITY_VERIFICATION_REQUIRED" 등).

                                ## 자주 보는 공통 에러
                                - 400 Bad Request: 요청 값 자체가 잘못됨(검증 실패, 토큰 형식 오류 등) — 재시도 전에 요청을 고쳐야 함
                                - 401 Unauthorized: 인증이 안 되었거나 만료됨 — 액세스 토큰이 만료된 경우 \
                                  `POST /api/v1/member/token/refresh`로 재발급을 먼저 시도하고, 그마저 실패하면 재로그인 필요
                                - 403 Forbidden: 인증은 됐지만 권한/계정 상태가 허용되지 않음(PENDING/FROZEN/BANNED 등)
                                - 404 / 409: 리소스가 없거나, 이미 존재/충돌하는 상태
                                - 428 Precondition Required: 본인인증처럼 선행 단계가 끝나지 않아 요청을 처리할 수 없음
                                - 429 Too Many Requests: 레이트리밋 초과
                                - 500 Internal Server Error: 서버 측 예외 — msg는 항상 고정 문구이며 원인은 노출하지 않음
                                """)
                        .version("v1.0.0"))
                // 전역 SecurityRequirement 미등록 — 각 엔드포인트에서 개별 선언
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH,
                                new SecurityScheme()
                                        .name(BEARER_AUTH)
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")
                                        .description("JWT 액세스 토큰을 입력하세요 (Bearer 제외)")));
    }

    @Bean
    public OpenApiCustomizer jwtAuthErrorResponseCustomizer() {
        return openApi -> openApi.getPaths().forEach((path, pathItem) ->
                pathItem.readOperationsMap().forEach((httpMethod, operation) -> {
                    // 클래스 레벨 @SecurityRequirement를 메서드에서 security = {}로 덮어도 springdoc이 상속 값을
                    // 그대로 내는 경우가 있어, JwtAuthFilter가 건너뛰는 경로는 여기서 인증 표기를 걷어낸다
                    // (필터를 안 거치는데 400/401/403/428이 문서에 달리는 모순 방지).
                    if (JwtAuthPathPolicy.isFreePassPath(path)) {
                        operation.setSecurity(null);
                        return;
                    }
                    if (!requiresBearerAuth(operation)) return;

                    ApiResponses responses = operation.getResponses();
                    putIfAbsent(responses, "400",
                            "요청 토큰이 없거나 유효하지 않은 토큰입니다. 또는 토큰의 회원 ID에 해당하는 회원이 존재하지 않습니다.");
                    putIfAbsent(responses, "401",
                            "액세스 토큰이 만료되었습니다. 이 필터는 더 이상 자동으로 재발급하지 않으므로, " +
                                    "클라이언트가 명시적으로 POST /api/v1/member/token/refresh를 호출해 재발급받아야 합니다. " +
                                    "refresh 토큰도 없거나 유효하지 않다면 그 요청도 401로 실패하며, 그때는 재로그인이 필요합니다.");
                    putIfAbsent(responses, "403",
                            "계정 상태가 정상(COMPLETE)이 아닙니다. PENDING(처리중) / FROZEN(동결) / BANNED(정지) 중 하나이며, " +
                                    "data 필드에 해당 MemberStatus 이름이 함께 담겨 옵니다.");

                    if (!JwtAuthPathPolicy.isAuthCheckExempt(path, httpMethod.name())) {
                        putIfAbsent(responses, "428",
                                "본인인증이 완료되지 않은 창작자(CREATOR)/관리자(MASTER)입니다. " +
                                        "POST /api/v1/member/auth/request → POST /api/v1/member/auth/check(identityVerificationId) " +
                                        "순서로 인증을 먼저 완료해야 합니다. 관객(AUDIENCE)은 본인인증 여부와 무관하게 " +
                                        "이 응답을 받지 않습니다.");
                    }
                }));
    }

    private boolean requiresBearerAuth(Operation operation) {
        return operation.getSecurity() != null
                && operation.getSecurity().stream().anyMatch(requirement -> requirement.containsKey(BEARER_AUTH));
    }

    private void putIfAbsent(ApiResponses responses, String code, String description) {
        if (responses.containsKey(code)) return;
        responses.addApiResponse(code, new ApiResponse().description(description));
    }
}

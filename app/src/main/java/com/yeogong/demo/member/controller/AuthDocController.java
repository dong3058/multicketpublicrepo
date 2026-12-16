package com.yeogong.demo.member.controller;

import com.yeogong.demo.member.dto.MemberLoginRequest;
import com.yeogong.demo.util.ApiResponseUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로그인/로그아웃은 Spring Security의 {@code LoginFilter}/{@code CustomLogOutHandler}가
 * 컨트롤러 도달 전에 요청을 가로채 처리한다({@link com.yeogong.demo.config.web.SecurityConfig} 참고).
 * 이 컨트롤러의 메서드는 실행되지 않으며, Swagger 문서 노출만을 위해 존재한다.
 */
@Tag(name = "Member", description = "회원 API")
@RestController
public class AuthDocController {

    @Operation(summary = "로그인",
            description = "이메일/비밀번호로 로그인합니다. 실제 인증은 `LoginFilter`가 컨트롤러 도달 전에 가로채 처리하며, " +
                    "이 메서드는 Swagger 문서화 목적으로만 존재합니다.\n\n" +
                    "**관리자(MASTER) 로그인도 이 경로를 그대로 사용합니다.** 별도의 관리자 전용 로그인 경로는 없으며, " +
                    "회원 타입(AUDIENCE/CREATOR/MASTER)에 관계없이 이 경로로 로그인한 뒤, 발급된 토큰의 권한에 따라 " +
                    "`/admin/**`(MASTER만) · `/creator/**`(CREATOR·MASTER만) 접근 가능 여부가 " +
                    "`SecurityConfig`에서 갈립니다.\n\n" +
                    "**응답은 웹/앱에 따라 달라집니다**(User-Agent로 자동 판별, 별도 헤더 불필요). 웹은 access를 " +
                    "`Authorization` 응답 헤더 + refresh를 `refresh_token` httpOnly 쿠키로 내려주고 body는 없습니다. " +
                    "앱(Android/iOS)은 access·refresh 둘 다 JSON body(`accessToken`, `refreshToken`)로 내려줍니다.\n\n" +
                    "**세션은 User-Agent로 판별한 OS(WEB/ANDROID/IOS) 단위로 구분됩니다** — 별도 헤더 없이 " +
                    "서버가 자동으로 판별하며, 같은 OS에서 다시 로그인하면 그 OS의 이전 세션을 덮어씁니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "로그인 성공. **웹**: 응답 바디는 없으며, " +
                    "`Authorization` 응답 헤더에 `Bearer {accessToken}` 형태로 액세스 토큰이, `Set-Cookie`로 " +
                    "`refresh_token`이 담겨서 옵니다. **앱**: 바디에 `{ \"accessToken\": ..., \"refreshToken\": ... }`이 담겨서 옵니다.",
                    headers = @Header(name = "Authorization", description = "Bearer {accessToken} — 웹에서만 내려옴"),
                    content = @Content(mediaType = "application/json",
                            examples = @ExampleObject(name = "앱 응답 예시",
                                    value = "{ \"accessToken\": \"eyJ...\", \"refreshToken\": \"eyJ...\" }"))),
            @ApiResponse(responseCode = "400", description = "비밀번호 불일치. 첫 실패부터 1시간 안에 5회 누적되면 423으로 바뀝니다(1시간이 지나면 횟수는 0부터 다시 셈, 로그인 성공 시에도 초기화)."),
            @ApiResponse(responseCode = "401", description = "그 외 인증 실패 — 존재하지 않는 회원(MEMBER_NOT_FOUND), " +
                    "창작자 가입 승인 대기중(MEMBER_PENDING), 동결 계정(MEMBER_FROZEN — 로그인 또는 비밀번호 재설정 인증 5회 실패로 동결됨, " +
                    "인증 메일이 자동 발송되며 POST /api/v1/mail/unFrozen으로 해제), " +
                    "이메일 미인증(EMAIL_NOT_VERIFIED). data 필드에 위 코드(LoginFailureCode)가 함께 담겨 옵니다."),
            @ApiResponse(responseCode = "403", description = "정지된 회원(MEMBER_BANNED). data 필드에 같은 코드가 담겨 옵니다 — " +
                    "JwtAuthFilter/TokenRefreshService가 정지 회원을 403으로 응답하는 것과 상태코드를 맞췄습니다."),
            @ApiResponse(responseCode = "423", description = "같은 이메일로 5회 연속 비밀번호 실패 시 계정이 동결(FROZEN)되며 " +
                    "423으로 응답합니다. 동결되면 이미 로그인된 모든 기기의 세션도 함께 삭제됩니다. " +
                    "이후 로그인 시도는 401(MEMBER_FROZEN)로 떨어지고 그때마다 인증 메일이 발송됩니다.")
    })
    @PostMapping("/member/request/login")
    public ResponseEntity<Void> login(@RequestBody MemberLoginRequest request) {
        throw new IllegalStateException("LoginFilter가 처리하므로 컨트롤러까지 도달하지 않습니다");
    }

    @Operation(summary = "로그아웃",
            description = "현재 로그인 세션을 종료합니다. 실제 처리는 `CustomLogOutHandler`가 컨트롤러 도달 전에 가로채 처리하며, " +
                    "이 메서드는 Swagger 문서화 목적으로만 존재합니다.\n\n" +
                    "**인증(Authorization 헤더)이 필요 없습니다** — `/api/v1/member/logout`은 permitAll 경로이며, 이 요청은 " +
                    "access 토큰이 아니라 refresh 토큰 자체로 세션을 식별합니다.\n\n" +
                    "**웹/앱 판별(`User-Agent` 헤더)** — 로그인과 동일한 규칙입니다. 헤더 값에 `ios` 또는 `android` " +
                    "문자열이 포함되면(대소문자 무관) 앱으로, 그 외(헤더가 없는 경우 포함)는 전부 웹으로 판별합니다.\n\n" +
                    "**웹**: refresh 토큰을 `refresh_token`이라는 이름의 httpOnly 쿠키에서 읽습니다 — 로그인 응답의 " +
                    "`Set-Cookie`로 내려받은 그 쿠키가 요청에 그대로 실려 와야 하며, 별도 바디는 필요 없습니다.\n\n" +
                    "**앱(Android/iOS)**: 요청 바디에 `{ \"refreshToken\": \"eyJ...\" }` 형태로, 필드명은 정확히 " +
                    "`refreshToken`(camelCase)으로 담아 보냅니다. 이 필드가 없거나 비어 있으면 400으로 거부됩니다.\n\n" +
                    "**로그아웃 범위는 그 refresh 토큰이 가리키는 세션 하나뿐입니다** — 세션 구분 단위가 더 이상 " +
                    "OS가 아니라 refresh 토큰 자체이므로, 같은 계정을 여러 기기/OS에서 로그인해 두었어도 지금 보낸 " +
                    "토큰의 세션만 지워지고 나머지는 그대로 유지됩니다. 세션이 지워지면 그 기기에 등록돼 있던 FCM " +
                    "토큰도 함께 정리됩니다.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = false,
                    description = "앱(Android/iOS)에서만 필요합니다. 웹은 쿠키로만 전달하므로 바디를 비워서 보냅니다.",
                    content = @Content(mediaType = "application/json",
                            examples = @ExampleObject(name = "앱 요청 예시", value = "{ \"refreshToken\": \"eyJ...\" }"))))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "로그아웃 성공",
                    content = @Content(schema = @Schema(implementation = ApiResponseUtil.class))),
            @ApiResponse(responseCode = "400", description = "refresh 토큰이 없거나 유효하지 않습니다 — 쿠키/바디에 토큰이 " +
                    "없는 경우(웹: `refresh_token` 쿠키 누락, 앱: `refreshToken` 필드 누락/빈 값), 서명이 맞지 않거나 " +
                    "형식이 잘못된 경우, 또는 access 토큰 등 refresh가 아닌 다른 종류의 토큰을 보낸 경우를 모두 포함합니다.")
    })
    @PostMapping("/member/logout")
    public ResponseEntity<ApiResponseUtil<Void>> logout() {
        throw new IllegalStateException("CustomLogOutHandler가 처리하므로 컨트롤러까지 도달하지 않습니다");
    }
}

package com.yeogong.demo.exception;

import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.util.ApiResponseUtil;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.sentry.Sentry;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.util.stream.Collectors;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(NonMemberException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleNonMemberException(NonMemberException e) {
        log.warn("NonMemberException: {}", e.getMessage());
        captureException(e, HttpStatus.NOT_FOUND);
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleResourceNotFoundException(ResourceNotFoundException e) {
        log.warn("ResourceNotFoundException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    @ExceptionHandler(AccessForbiddenException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleAccessForbiddenException(AccessForbiddenException e) {
        log.warn("AccessForbiddenException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleUnauthorizedException(UnauthorizedException e) {
        log.warn("UnauthorizedException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    /**
     * 비밀번호 변경 시 현재 비밀번호 연속 실패로 이 기기의 refresh 세션을 지운 경우(웹 refresh 쿠키 삭제는
     * MemberController가 한다). 앱은 이 코드를 받으면 로컬 토큰을 버리고 로그인 화면으로 보낸다.
     */
    @ExceptionHandler(PasswordChangeLockedException.class)
    public ResponseEntity<ApiResponseUtil<String>> handlePasswordChangeLockedException(PasswordChangeLockedException e) {
        log.warn("PasswordChangeLockedException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage(), "PASSWORD_CHANGE_ATTEMPTS_EXCEEDED"));
    }

    @ExceptionHandler(ResourceConflictException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleResourceConflictException(ResourceConflictException e) {
        log.warn("ResourceConflictException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    /**
     * {@code @Valid}가 붙은 {@code @RequestBody}의 필드 검증 실패. 이 핸들러가 없으면 앱이 쓰는
     * {@code ApiResponseUtil} 포맷이 아니라 Spring Boot 기본 에러 응답이 그대로 나가 같은 400인데도
     * 클라이언트가 파싱하는 응답 스키마 자체가 달라진다.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleMethodArgumentNotValidException(
            MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(err -> err.getField() + ": " + describeFieldError(err))
                .collect(Collectors.joining(", "));
        log.warn("MethodArgumentNotValidException: {}", message);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponseUtil.FailApiResponse(message));
    }

    /** {@code @RequestParam}/{@code @PathVariable}에 직접 붙은 제약(예: {@code @Min})이 깨진 경우. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleHandlerMethodValidationException(
            HandlerMethodValidationException e) {
        String message = e.getValueResults().stream()
                .map(ParameterValidationResult::toString)
                .collect(Collectors.joining(", "));
        log.warn("HandlerMethodValidationException: {}", message);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponseUtil.FailApiResponse(
                        message.isBlank() ? "요청 값이 올바르지 않습니다." : message));
    }

    /** {@code @Validated} 클래스의 빈 검증(JSR-380)이 메서드 호출 지점에서 깨진 경우. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleConstraintViolationException(ConstraintViolationException e) {
        String message = e.getConstraintViolations().stream()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .collect(Collectors.joining(", "));
        log.warn("ConstraintViolationException: {}", message);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponseUtil.FailApiResponse(message));
    }

    private String describeFieldError(FieldError error) {
        return error.getDefaultMessage() != null ? error.getDefaultMessage() : "값이 올바르지 않습니다";
    }

    /**
     * {@code SocialAuthService}(SDK 토큰 기반 소셜 로그인, {@code POST /api/member/oauth2/login})처럼
     * 필터 체인이 아니라 일반 {@code @Service}/{@code @Controller} 흐름에서 던져지는 경우만 여기로 온다
     * — {@code CustomUserDetailService}/{@code CustomOAuth2Service}처럼 Spring Security 인증 필터
     * 체인 안에서 던져지는 경우는 {@code LoginFilter#unsuccessfulAuthentication}이나
     * {@code CustomOAuth2LoginFailer}가 먼저 가로챈다({@link MailAuthError} javadoc 참고). 이 핸들러가
     * 없으면 RuntimeException.class로 떨어져 500이 됐다(task.md 4-1).
     */
    @ExceptionHandler(MailAuthError.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleMailAuthError(MailAuthError e) {
        log.warn("MailAuthError: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    @ExceptionHandler(TicketException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleTicketException(TicketException e) {
        log.warn("TicketException: {}", e.getMessage());
        captureException(e, HttpStatus.BAD_REQUEST);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    /** 연령 제한 공연 구매에 본인인증(또는 생년월일)이 필요한 경우 — JwtAuthFilter의 본인인증 게이트와 같은 428. */
    @ExceptionHandler(IdentityVerificationRequiredException.class)
    public ResponseEntity<ApiResponseUtil<String>> handleIdentityVerificationRequiredException(
            IdentityVerificationRequiredException e) {
        log.warn("IdentityVerificationRequiredException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage(), "IDENTITY_VERIFICATION_REQUIRED"));
    }

    /** 비밀번호 재설정 인증 5회 실패로 계정이 동결된 경우 — LoginFilter의 로그인 5회 실패 동결과 같은 423. */
    @ExceptionHandler(AccountFrozenException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleAccountFrozenException(AccountFrozenException e) {
        log.warn("AccountFrozenException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.LOCKED)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    /** 구매 자격 미달(19세 공연 연령 미달, 회원 유형 무관) — 400 + data에 사유 코드. */
    @ExceptionHandler(PurchaseEligibilityException.class)
    public ResponseEntity<ApiResponseUtil<String>> handlePurchaseEligibilityException(
            PurchaseEligibilityException e) {
        log.warn("PurchaseEligibilityException: code={}, {}", e.getCode(), e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage(), e.getCode()));
    }

    /**
     * {@code @RequireBusinessAuth}가 붙은 메서드(현재는 공연 등록)에서 creator의 계좌 인증
     * ({@code Member.businessAuthCompleted})이 완료되지 않은 경우. client가 다른 4xx 실패와
     * 구분해서 계좌 인증 화면으로 유도할 수 있도록, status는 다른 예외들과 겹치지 않는
     * {@code PAYMENT_REQUIRED}(402)를 쓰고 응답 body의 data에 기계 판독용 코드 문자열을 함께 싣는다.
     */
    @ExceptionHandler(BusinessAuthRequiredException.class)
    public ResponseEntity<ApiResponseUtil<String>> handleBusinessAuthRequiredException(BusinessAuthRequiredException e) {
        log.warn("BusinessAuthRequiredException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage(), "BUSINESS_AUTH_REQUIRED"));
    }

    /**
     * refresh 기반 access 재발급(task.md 8번, {@code TokenRefreshService})이 실패한 경우 — 항상
     * "다시 로그인해주세요" 부류라 다른 4xx와 겹치지 않는 401로 응답해서 클라이언트가 재로그인
     * 화면으로 보내야 하는 신호임을 명확히 구분할 수 있게 한다.
     */
    @ExceptionHandler(RefreshTokenInvalidException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleRefreshTokenInvalidException(RefreshTokenInvalidException e) {
        log.warn("RefreshTokenInvalidException: {}", e.getMessage());
        // 기본은 401이지만, BANNED 회원 케이스는 TokenRefreshService가 403으로 실어 보낸다
        // (JwtAuthFilter/LoginFilter의 BANNED 처리와 상태코드를 맞추기 위함).
        return ResponseEntity.status(e.getHttpStatus())
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    /**
     * 구글/애플 SDK 토큰 교환 실패(task.md 4-2). provider가 4xx로 거부했으면 400(우리 요청 문제),
     * 5xx거나 응답을 못 읽었으면 502(provider 쪽 문제)로 이미 구분되어 온다 — 여기서는 그 status를
     * 그대로 쓰고, provider가 내려준 원본 error 코드를 응답 data와 로그에 실어준다.
     */
    @ExceptionHandler(SocialTokenExchangeException.class)
    public ResponseEntity<ApiResponseUtil<String>> handleSocialTokenExchangeException(SocialTokenExchangeException e) {
        log.warn("SocialTokenExchangeException: {} (providerError={})", e.getMessage(), e.getProviderError());
        captureException(e, e.getStatus());
        return ResponseEntity.status(e.getStatus())
                .body(ApiResponseUtil.FailApiResponse(e.getMessage(), e.getProviderError()));
    }

    /**
     * {@code GET /app-version/current}에서 해당 플랫폼으로 등록된 버전이 아직 하나도 없는 경우
     * ({@code AppVersionService.getCurrentVersion}). 관리자가 아직 버전을 등록하지 않은 정상적인
     * 상태라 {@code Sentry.captureException}은 생략한다.
     */
    @ExceptionHandler(AppVersionNotFoundException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleAppVersionNotFoundException(AppVersionNotFoundException e) {
        log.warn("AppVersionNotFoundException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    /**
     * 탈퇴 제한 사유가 있는 회원의 탈퇴 요청. 탈퇴 버튼은 항상 노출되므로 정상적인 사용 흐름이라
     * {@code Sentry.captureException}은 생략하고, data에 막힌 사유와 탈퇴 가능일을 실어 화면에서 그대로 안내하게 한다.
     */
    @ExceptionHandler(WithdrawalNotAllowedException.class)
    public ResponseEntity<ApiResponseUtil<Object>> handleWithdrawalNotAllowedException(
            WithdrawalNotAllowedException e) {
        log.info("WithdrawalNotAllowedException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage(), e.getEligibility()));
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleRateLimitExceededException(RateLimitExceededException e) {
        log.warn("RateLimitExceededException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    /**
     * {@code com.yeogong.demo.payment.service.PortOneAvailabilityGuard#assertAvailable}의 사전 체크와
     * 실제 PortOne 호출 사이의 레이스 컨디션(체크 시점엔 CLOSED였는데 그 직후 서킷브레이커가 OPEN으로
     * 바뀌는 경우)에 resilience4j AOP 프록시가 던지는 예외. 버그가 아니라 예상 가능한 타이밍 문제라
     * {@code Sentry.captureException}은 생략하고 {@code log.warn}만 남긴다.
     */
    @ExceptionHandler(CallNotPermittedException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleCallNotPermittedException(CallNotPermittedException e) {
        log.warn("CallNotPermittedException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponseUtil.FailApiResponse("결제 서비스가 일시적으로 원활하지 않습니다. 잠시 후 다시 시도해주세요."));
    }

    /**
     * {@code IniServiceAvailabilityGuard} — KG이니시스 API(계좌인증/AML 정보등록·지급요청)를 직접
     * 호출하는 컨트롤러 엔드포인트가 임시로 막혀 있을 때(task.md, "KG이니시스 API 임시 비활성화" 항목).
     * 예상된 조치라 버그가 아니므로 {@code Sentry.captureException}은 생략한다
     * ({@code CallNotPermittedException} 핸들러와 동일한 판단).
     */
    @ExceptionHandler(IniServiceTemporarilyDisabledException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleIniServiceTemporarilyDisabledException(
            IniServiceTemporarilyDisabledException e) {
        log.warn("IniServiceTemporarilyDisabledException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    /**
     * enum 필드에 정의되지 않은 값이 오는 등, 요청 본문을 파싱하는 단계에서 실패한 경우.
     * 이 핸들러가 없으면 RuntimeException.class로 떨어져 500으로 처리된다.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
        log.warn("HttpMessageNotReadableException: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponseUtil.FailApiResponse("요청 본문을 읽을 수 없습니다. 값의 형식을 확인해주세요."));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleIllegalArgumentException(IllegalArgumentException e) {
        log.warn("IllegalArgumentException: {}", e.getMessage());
        captureException(e, HttpStatus.BAD_REQUEST);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponseUtil.FailApiResponse(e.getMessage()));
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ApiResponseUtil<Void>> handleRuntimeException(RuntimeException e) {
        // captureException을 log.error보다 먼저 호출한다 — sentry.logs.enabled=true면 뒤이은
        // log.error(..., e)의 Logback appender가 같은 예외를 태그 없이 먼저 캡처해버려서, Sentry SDK의
        // 중복 감지에 걸려 http.status_code 태그가 붙은 이 캡처가 조용히 버려지는 문제가 있었다.
        captureException(e, HttpStatus.INTERNAL_SERVER_ERROR);
        log.error("RuntimeException: {}", e.getMessage(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponseUtil.FailApiResponse("서버 오류가 발생했습니다."));
    }

    /** Sentry 이벤트에 실제로 응답한 HTTP 상태코드를 {@code http.status_code} 태그로 남겨, 대시보드에서 4xx/5xx를 구분할 수 있게 한다. */
    private void captureException(Throwable e, HttpStatus status) {
        Sentry.withScope(scope -> {
            scope.setTag("http.status_code", String.valueOf(status.value()));
            Sentry.captureException(e);
        });
    }
}

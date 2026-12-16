package com.yeogong.demo.security.filter;

import java.util.List;

/**
 * {@link JwtAuthFilter}의 경로 예외 규칙을 한 곳에 모아둔 정책 클래스.
 * Swagger 문서 생성기({@code SwaggerConfig})도 동일한 규칙을 참조해서, 필터 동작과 문서가 어긋나지 않도록 한다.
 */
public final class JwtAuthPathPolicy {

    private JwtAuthPathPolicy() {
    }

    /**
     * JWT 검증 자체를 건너뛰는 경로(prefix 매칭).
     *
     * <p>{@code SecurityConfig.freePath}(인가 레벨 permitAll)와는 별개의 목록이라 항상 같이 맞춰야
     * 한다 — 한쪽만 열면 다른 쪽에서 막힌다: {@code freePath}에만 있으면 이 필터가 토큰 없음을 이유로
     * 400을 던지고, 여기에만 있으면 {@code authorizeHttpRequests().anyRequest().authenticated()}가
     * (이 필터가 SecurityContext를 채우지 않으므로) 401로 막는다. 아래 경로들은 전부 로그인 자체가
     * 필요 없는 기능이라(회원가입, 비밀번호 재설정, 키워드 조회, 클릭 로그, 소셜 로그인, refresh 재발급
     * 등) 로그인 상태에 따라 응답이 달라질 일이 없다 — 로그인 여부에 따라 개인화가 달라지는
     * {@code /api/performances}, {@code /api/overseas/performances} 등은 여기 대신
     * {@link #OPTIONAL_AUTH_PATH}로 분리돼 있다(토큰이 있으면 SecurityContext를 채워서 개인화에 쓴다).</p>
     */
    public static final List<String> FREE_PASS_PATH = List.of(
            "/swagger-ui",
            "/v3/api-docs",
            "/api/v1/mail",
            "/api/v1/performances/autoComplete", // 국내/해외 통합 자동완성 — /api/v1/overseas/performances/autoComplete는 폐지됨
            "/api/v1/performances/main-banner", // 메인 배너 공연 목록 — 모든 요청이 같은 캐시 결과를 받는 공용 목록이라 로그인 여부와 무관
            "/api/v1/festivals", // 연극제·축제 탭 목록·카드 안 공연 목록 — 개인화가 없는 공용 목록이라 로그인 여부와 무관
            "/api/v1/member/logout",
            "/portone-webhook",
            "/api/v1/member/oauth2/login", // 클라이언트 SDK 토큰 기반 소셜 로그인 — 로그인 전 호출이므로 JWT 없이 통과시켜야 함
            "/api/v1/member/token/refresh", // access 만료 후 refresh로 재발급받는 경로 — 만료된 access밖에 없는 상태에서 호출되므로 JWT 검증을 건너뛰어야 함(TokenController가 자체적으로 refresh를 검증)
            "/webhooks/r2/object-event",
            "/api/v1/settlement-test", // 정산 지급요청 연동 테스트 — 플래그(settlement.test-endpoint-enabled)로 켤 때만 존재하는 경로(SettlementTransferTestController)
            "/p", // 공연 공유 카드(ShareController, GET /p/{id}) — 메신저 링크 미리보기 크롤러·앱 딥링크 랜딩이 호출, 로그인 여부와 무관
            // 아래 4개는 SecurityConfig.freePath(permitAll)에는 있었지만 이 목록에는 빠져 있던
            // 경로들 — 토큰 없이 호출하면 이 필터가 400으로 막고 있었다(freePath와 상태 불일치).
            "/api/v1/member/request/signUp", // 회원가입 — 로그인 전 호출
            "/api/v1/member/password/reset", // 비밀번호 재설정 요청 — 로그인 전 호출
            "/api/v1/keyword", // 검색 키워드 조회 — SearchKeywordController에 "인증 불필요"로 명시됨
            "/api/v1/logs", // 클릭 로그 — 비로그인 사용자도 전송 가능
            "/api/v1/notice/urgent", // 앱 업데이트/서버 장애 긴급 공지 폴링 — 서버·인증 인프라 장애 상황에서도 조회 가능해야 함(task.md 1번)
            "/api/v1/notice/list", // 일반 화면 공지사항 목록 조회 — 비로그인 접근 가능(task.md 공지 관련 추가 지시 6번)
            "/api/v1/notice/refund-policy", // 환불 비율 정책 조회 — 특정 회원과 무관한 정적 정책 조회(task.md 3번)
            "/api/v1/app-version/current", // 현재 앱 버전 조회 — 위 /api/v1/notice/urgent와 같은 이유로 JWT 검증 자체를 건너뛰어야 함(task.md 6번)
            "/api/v1/fcm/token/valid", // fcm 토큰 유효성 확인 — 특정 회원과 무관하게 토큰 값 자체만으로 조회하므로 로그인 여부와 무관하게 호출 가능해야 함
            "/api/v1/banner", // 홈 배너 목록 조회 — BannerController에 "로그인 여부와 무관하게 호출 가능"으로 명시됨
            "/api/v1/consent-document" // 약관 본문 조회 — 회원가입 전 온보딩 화면에서도 호출돼야 함(ConsentDocumentController)
    );

    /**
     * 본인인증(authCheck) 게이트에서 제외되는 경로(정확히 일치) — {@link #OPTIONAL_AUTH_PATH}에는
     * 없는, 로그인 자체는 필요하지만 본인인증까지는 요구하지 않는 경로만 여기 추가한다.
     * auth/request, auth/check는 본인인증을 완료시키는 절차 자체라 막으면 교착 상태가 되므로 필수 예외.
     * /api/member/me, DELETE /api/member(탈퇴)는 인증 없이도 자기 정보 조회·탈퇴는 허용하기로 함.
     *
     * <p>{@code isAuthCheckExempt()}는 이 목록에 더해 {@link #isOptionalAuthPath}도 함께
     * 확인한다 — 로그인 자체가 선택인 경로(비로그인으로도 조회 가능한 공연 목록/상세 등)를 토큰을
     * 들고 호출했다는 이유만으로 본인인증 미완료 시 막아버리면, 비로그인 사용자보다 더 엄격하게
     * 취급하는 모순이 생긴다(토큰 없이 호출 → 통과, 토큰은 있는데 본인인증 전 → 428로 차단).</p>
     */
    public static final List<String> AUTH_CHECK_EXEMPT_PATH = List.of(
            "/api/v1/member/auth/request",
            "/api/v1/member/auth/check",
            "/api/v1/member/me"
    );

    /**
     * JWT가 없어도(Authorization 헤더 자체가 없어도) 통과시키는 경로 — 단, 헤더가 있다면 여전히
     * 유효성 검증은 거친다(무효/만료 토큰이면 400). auth/request, auth/check는 이메일 찾기
     * (EMAIL_FIND) 목적으로 로그인 없이도 호출돼야 하고, 일반 본인인증(IDENTITY)은 기존처럼
     * 로그인이 필요하므로 로그인 여부는 서비스 레이어(MemberService)에서 다시 판별한다.
     *
     * <p>공연 목록/상세(국내는 목록·상세, 해외는 목록만 — 해외 상세는 상세 화면이 없어 삭제됨)도
     * 여기 포함된다 — 비로그인 조회는 그대로 허용하면서, 로그인 상태면 {@code JwtAuthFilter}가
     * SecurityContext를 채워줘서 {@code MemberService#securityMemberRead()}로 회원을 식별해
     * 응답에 개인화 정보(예: 즐겨찾기 여부)를 실을 수 있다.</p>
     */
    public static final List<String> OPTIONAL_AUTH_PATH = List.of(
            "/api/v1/member/auth/request",
            "/api/v1/member/auth/check"
    );

    public static boolean isOptionalAuthPath(String path) {
        if (OPTIONAL_AUTH_PATH.stream().anyMatch(path::equals)) return true;
        // "/api/v1/performances"(목록), "/api/v1/performances/recommend"(추천), "/api/v1/performances/{숫자
        // id}"(상세)를 허용한다. recommend는 비로그인이면 고정된 기본 추천을, 로그인이면 토큰으로 채워진
        // SecurityContext를 이용해 회원 맞춤 추천을 내려준다(task.md 2번).
        if (path.equals("/api/v1/performances")) return true;
        if (path.equals("/api/v1/performances/recommend")) return true;
        // 공연임박 목록 — 비로그인 조회는 그대로 허용하되, 로그인 상태면 회원이 차단한 공연을 빼야 해서 토큰을 읽는다.
        if (path.equals("/api/v1/performances/imminent")) return true;
        if (path.matches("/api/v1/performances/\\d+")) return true;
        // v2(지역이 region, #138) 공연 상세도 같은 이유로 선택적 인증 — api-versioning 스킬 참고.
        if (path.matches("/api/v2/performances/\\d+")) return true;
        // 해외 공연은 목록만 남아 있다 — 상세 조회(GET /api/v1/overseas/performances/{id})는
        // 상세 화면 자체가 없어지며 삭제됨(task.md 5-1). 자동완성은 국내/해외 통합
        // "/api/v1/performances/autoComplete"로 옮겨갔으므로 여기서 신경 쓸 필요 없다.
        return path.equals("/api/v1/overseas/performances");
    }

    public static boolean isFreePassPath(String path) {
        return FREE_PASS_PATH.stream().anyMatch(path::startsWith);
    }

    public static boolean isAuthCheckExempt(String path, String httpMethod) {
        if (AUTH_CHECK_EXEMPT_PATH.stream().anyMatch(path::equals)) return true;
        // 로그인 자체가 선택인 경로(OPTIONAL_AUTH_PATH)는 본인인증도 당연히 요구하지 않는다 —
        // 그렇지 않으면 토큰을 보낸 미인증 회원이 토큰을 아예 안 보낸 비로그인 사용자보다 못한
        // 대우(428 차단)를 받는 모순이 생긴다.
        if (isOptionalAuthPath(path)) return true;
        return path.equals("/api/v1/member") && "DELETE".equalsIgnoreCase(httpMethod);
    }
}

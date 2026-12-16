package com.yeogong.demo.member.controller;

import com.yeogong.demo.consent.dto.ConsentHistoryResponse;
import com.yeogong.demo.consent.dto.ConsentRecordRequest;
import com.yeogong.demo.exception.PasswordChangeLockedException;
import com.yeogong.demo.member.dto.AuthCheckResponse;
import com.yeogong.demo.member.dto.AuthRequestRequest;
import com.yeogong.demo.member.dto.AuthVerificationRequest;
import com.yeogong.demo.member.dto.AuthVerificationResponse;
import com.yeogong.demo.member.dto.EmailChangeRequest;
import com.yeogong.demo.member.dto.MemberCreateRequest;
import com.yeogong.demo.member.dto.MemberResponse;
import com.yeogong.demo.member.dto.MemberUpdateRequest;
import com.yeogong.demo.member.dto.PasswordChangeRequest;
import com.yeogong.demo.member.dto.PasswordResetRequest;
import com.yeogong.demo.member.dto.WithdrawalEligibilityResponse;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.util.jwt.RefreshCookieSupport;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Member", description = "회원 API")
@RestController
@RequestMapping("/member")
@RequiredArgsConstructor
public class MemberController {

    private final MemberService memberService;
    private final RefreshCookieSupport refreshCookieSupport;

    @Operation(summary = "회원 정보 수정",
            description = "닉네임, 성별, 프로필 이미지(null이 아닐 때만), 관심 장르(genreUpdate로 추가/삭제), " +
                    "지역, 주문 관련 알림(FCM 푸시) 수신 동의 여부·이메일 알림 수신 동의 여부(각각 null이 " +
                    "아닐 때만)를 수정합니다. 관객(AUDIENCE)은 본인인증 없이 이름(name)·휴대폰 번호(phoneNumber, " +
                    "하이픈 없이 숫자만 10~11자리)를 직접 입력할 수 있고(null이면 변경 안 함, 입력값은 검증되지 않은 " +
                    "자기신고 값이며 요청 즉시 캐시에 반영됨), 관객이 아닌 회원이 보내면 400입니다. " +
                    "유료 공연 구매에는 이 두 값이 필수입니다(POST /ticket/purchase 참고). " +
                    "생년월일은 이 API로 변경되지 않습니다(요청 필드 자체가 없음). " +
                    "creator의 계좌/파트너 정보 수정은 별도 API(POST/PATCH /api/business-auth)로 " +
                    "분리되어 있습니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "수정 성공",
            content = @Content(schema = @Schema(implementation = MemberResponse.class)))
    @ApiResponse(responseCode = "400", description = "요청 값 검증 실패(닉네임 공백, 휴대폰 번호 형식 오류 등) 또는 " +
            "관객이 아닌 회원이 name/phoneNumber를 보낸 경우")
    @PatchMapping("/me")
    public ResponseEntity<MemberResponse> updateMember(@RequestBody @Valid MemberUpdateRequest request) {
        return ResponseEntity.ok(memberService.updateMember(request));
    }

    @Operation(summary = "계정 이메일 변경",
            description = "로컬(이메일) 계정의 이메일을 변경합니다. 소셜 로그인 계정은 이메일이 OAuth " +
                    "제공자 소유이므로 변경할 수 없습니다(호출 시 예외). 호출 전에 새 이메일로 " +
                    "POST /mail/send(AUTH) → POST /mail/verify를 먼저 완료해야 하며, 인증이 되어 " +
                    "있지 않으면 예외가 발생합니다. 기존 로그인 세션은 JWT가 memberId 기준이라 " +
                    "이메일 변경 후에도 그대로 유지됩니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "변경 성공",
            content = @Content(schema = @Schema(implementation = MemberResponse.class)))
    @PatchMapping("/email")
    public ResponseEntity<MemberResponse> changeEmail(@RequestBody @Valid EmailChangeRequest request) {
        return ResponseEntity.ok(memberService.changeEmail(request));
    }

    @Operation(summary = "내 정보 조회",
            description = "현재 로그인한 회원의 정보(Member 엔티티 정보)만 반환합니다 — creator의 계좌/파트너 " +
                    "인증 정보(BusinessAuth)는 포함하지 않습니다. " +
                    "본인인증(authCheck) 게이트 예외 경로 — 본인인증을 하지 않은 회원도 호출할 수 있습니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = MemberResponse.class)))
    @GetMapping("/me")
    public ResponseEntity<MemberResponse> readMe() {
        return ResponseEntity.ok(memberService.readMeService());
    }

    @Operation(summary = "회원가입",
            description = "이메일 인증 완료 후 로컬 계정을 생성합니다.")
    @ApiResponse(responseCode = "200", description = "가입 성공",
            content = @Content(schema = @Schema(implementation = MemberResponse.class)))
    @PostMapping("/request/signUp")
    public ResponseEntity<MemberResponse> create(@RequestBody @Valid MemberCreateRequest request) {
        return ResponseEntity.ok(memberService.create(request));
    }

    @Operation(summary = "회원 탈퇴",
            description = "현재 로그인한 회원을 탈퇴 처리합니다. 요청 즉시 탈퇴 상태가 되고 찜·차단·약관 동의·" +
                    "공연 등록 임시저장·본인이 쓴 문의/신고가 삭제되며, 이후 서버가 비동기로 회원 정보 자체를 " +
                    "완전히 삭제합니다(복구 불가 — 같은 소셜 계정으로 다시 로그인하면 신규 가입으로 처리됩니다). " +
                    "예매·결제·정산 내역은 보존되며, 다른 화면에서 이 회원은 \"탈퇴한 회원\"으로 표시됩니다. " +
                    "본인인증(authCheck) 게이트 예외 경로 — 본인인증을 하지 않은 회원도 탈퇴할 수 있습니다.\n\n" +
                    "탈퇴 처리 중 서버가 OAuth 연동 계정(구글/카카오/네이버/애플)의 provider 측 연동 해제(unlink)도 " +
                    "비동기로 자동 시도합니다 — provider 호출이 실패(만료/무효 토큰 등)해도 탈퇴 자체는 항상 " +
                    "성공하며, 클라이언트가 이 결과를 별도로 신경 쓸 필요는 없습니다. 또한 이 계정으로 로그인해 " +
                    "있던 **모든 기기**의 세션이 함께 종료됩니다(일반 로그아웃과 달리 요청한 기기 하나만 " +
                    "종료되는 게 아닙니다).\n\n" +
                    "**탈퇴 제한** — 탈퇴 버튼은 앱 정책상 항상 노출하고, 아래 경우에는 409로 막습니다. 응답 message는 " +
                    "사용자에게 그대로 보여줄 문구이고, data에 막힌 사유 전체(reasons)와 탈퇴 가능일(availableFrom)이 실립니다.\n" +
                    "- 관객/창작자 공통: 관람일이 지나지 않은(당일 포함) 정상 예매 티켓 — 마지막 관람일 다음 날부터 가능\n" +
                    "- 창작자: 예매 가능한 회차가 열린 공연(오픈런 포함) — 마지막 회차 다음 날부터 가능\n" +
                    "- 창작자: 본인 공연에 관람일이 남은 관객 예매 — 마지막 관람일 다음 날부터 가능",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "204", description = "탈퇴 성공")
    @ApiResponse(responseCode = "409", description = "탈퇴 제한 사유 있음 — data에 막힌 사유와 탈퇴 가능일",
            content = @Content(schema = @Schema(implementation = WithdrawalEligibilityResponse.class)))
    @DeleteMapping
    public ResponseEntity<Void> delete() {
        memberService.delete();
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "비밀번호 재설정",
            description = "사전에 같은 이메일로 POST /mail/send(인증 코드 발송) → POST /mail/verify(인증)를 " +
                    "완료한 뒤, 그 이메일과 새 비밀번호를 담아 호출합니다. 로컬 계정(이메일 가입)에만 적용됩니다. " +
                    "재설정되면 기존 비밀번호로 로그인돼 있던 모든 기기가 로그아웃됩니다. " +
                    "(/mail/verify 인증 코드를 1시간 안에 5번 틀리면 계정이 동결되고 423을 돌려줍니다.) " +
                    "비밀번호는 다른 회원 정보 수정과 달리 Redis 회원 정보 캐시가 참조하지 않는 필드라, " +
                    "이 API는 캐시 즉시 갱신을 호출하지 않습니다.")
    @ApiResponse(responseCode = "200", description = "비밀번호 재설정 성공")
    @ApiResponse(responseCode = "400", description = "재설정이 불가능한 계정(탈퇴 회원, 소셜 로그인 계정)")
    @ApiResponse(responseCode = "403", description = "이메일 인증(POST /mail/verify, forPasswordReset=true)을 안 했거나 10분이 지나 만료됨, 또는 동결(FROZEN) 계정(먼저 POST /mail/unFrozen으로 해제)")
    @ApiResponse(responseCode = "404", description = "존재하지 않는 회원")
    @PostMapping("/password/reset")
    public ResponseEntity<Void> resetPassword(@RequestBody @Valid PasswordResetRequest request) {
        memberService.resetPassword(request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "비밀번호 변경 (로그인 상태)",
            description = "로그인한 회원이 이메일 인증 없이 현재 비밀번호 확인만으로 바로 비밀번호를 변경합니다. " +
                    "이메일 인증이 필요한 비로그인 상태의 재설정은 POST /password/reset을 사용합니다. " +
                    "로컬 계정에만 적용되며, 소셜 로그인 계정은 비밀번호가 없어 호출 시 예외가 발생합니다. " +
                    "변경되면 모든 기기(현재 기기 포함)의 세션이 종료되어 다시 로그인해야 합니다. " +
                    "비밀번호는 다른 회원 정보 수정과 달리 Redis 회원 정보 캐시가 참조하지 않는 필드라, " +
                    "이 API는 캐시 즉시 갱신을 호출하지 않습니다. " +
                    "현재 비밀번호를 첫 실패부터 1시간 안에 5회 틀리면 요청한 기기만 로그아웃됩니다(계정 동결 없음) — 앱은 body의 " +
                    "refreshToken, 웹은 refresh 쿠키로 기기를 식별합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "변경 성공 — 모든 기기 로그아웃(현재 기기 포함), 다시 로그인 필요")
    @ApiResponse(responseCode = "400", description = "현재 비밀번호 불일치(남은 시도 횟수를 메시지에 포함), 또는 소셜 로그인 계정(비밀번호 변경 불가)")
    @ApiResponse(responseCode = "401", description = "현재 비밀번호 5회 실패로 이 기기를 로그아웃함 — data: PASSWORD_CHANGE_ATTEMPTS_EXCEEDED")
    @PatchMapping("/password")
    public ResponseEntity<Void> changePassword(@RequestBody @Valid PasswordChangeRequest request,
                                               HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        String refreshToken = request.refreshToken() != null
                ? request.refreshToken()
                : refreshCookieSupport.read(httpRequest).orElse(null);
        try {
            memberService.changePassword(request, refreshToken);
        } catch (PasswordChangeLockedException e) {
            refreshCookieSupport.clear(httpResponse);
            throw e;
        }
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "본인인증 요청 / 이메일 찾기 요청",
            description = "identityVerificationId 를 Redis에 10분간 저장 후 반환합니다. " +
                    "purpose가 IDENTITY(기본값)면 로그인이 필요하며 memberId와 함께 반환합니다. " +
                    "purpose가 EMAIL_FIND면 로그인 없이 호출할 수 있고(Authorization 헤더 생략), memberId는 null로 반환됩니다. " +
                    "본인인증(authCheck) 게이트 예외 경로 — 본인인증을 완료시키는 절차 자체이므로 " +
                    "본인인증 여부와 무관하게 항상 호출할 수 있습니다. " +
                    "purpose=IDENTITY 본인인증은 관객·창작자 모두 가능합니다(마이페이지 사전 인증, 19세 관람 공연 " +
                    "예매 전 인증). EMAIL_FIND는 회원 유형과 무관합니다.",
            // JwtAuthPathPolicy상 OPTIONAL_AUTH_PATH라 토큰 없이도 호출은 되지만(purpose=EMAIL_FIND),
            // purpose=IDENTITY(기본값)에서는 토큰이 실질적으로 필요하다 — 예전엔 이 사실이 description
            // 문장에만 적혀 있고 security 어노테이션 자체는 비어 있어(=문서상 완전 무인증) 계약 테스트에서
            // 걸러지지 않았다. bearerAuth를 걸어 "토큰을 보낼 수 있고, 보낼 필요가 있을 수도 있다"는
            // 사실을 기계가 읽을 수 있게 한다(토큰이 있으면 JwtAuthFilter가 검증하므로 400/401/403도 실제로
            // 발생할 수 있다 — jwtAuthErrorResponseCustomizer가 자동으로 병기한다).
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "저장 성공",
            content = @Content(schema = @Schema(implementation = AuthVerificationResponse.class)))
    @PostMapping("/auth/request")
    public ResponseEntity<AuthVerificationResponse> requestAuth(
            @RequestBody(required = false) AuthRequestRequest request) {
        return ResponseEntity.ok(
                memberService.requestAuth(request == null ? null : request.purpose()));
    }

    @Operation(summary = "본인인증 확인 / 이메일 찾기",
            description = "purpose로 처리 방식이 갈립니다. " +
                    "purpose가 EMAIL_FIND면 로그인 없이(Authorization 헤더 생략) 본인인증 요청(POST /auth/request, " +
                    "purpose=EMAIL_FIND)에서 발급받은 identityVerificationId로 PortOne 본인인증 결과를 조회해 " +
                    "일치하는 회원의 email을 응답으로 돌려줍니다(그 외 필드는 무시됩니다). " +
                    "purpose가 IDENTITY(기본값)이거나 비어 있으면 로그인한 회원(creator 포함 전 유형 동일)이 " +
                    "본인인증 요청에서 발급받은 identityVerificationId로 PortOne 본인인증 상태를 확인합니다 " +
                    "(응답의 email은 null). creator의 계좌/파트너 인증은 이 본인인증 이후 별도 API " +
                    "(POST/PATCH /api/business-auth)로 진행합니다. " +
                    "본인인증(authCheck) 게이트 예외 경로 — 본인인증을 완료시키는 절차 자체이므로 " +
                    "본인인증 여부와 무관하게 항상 호출할 수 있습니다. " +
                    "purpose=IDENTITY 본인인증은 관객·창작자 모두 가능하며, 프로필 생년월일은 이 경로로만 저장됩니다.",
            // /auth/request와 동일한 이유 — purpose=IDENTITY면 토큰이 필요하다.
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "인증 성공",
            content = @Content(schema = @Schema(implementation = AuthCheckResponse.class)))
    @PostMapping("/auth/check")
    public ResponseEntity<AuthCheckResponse> checkAuth(
            @RequestBody @Valid AuthVerificationRequest request) {
        return ResponseEntity.ok(memberService.checkAuth(request));
    }

    @Operation(summary = "약관 동의 이력 기록",
            description = "로그인한 회원의 약관 동의 이력을 append-only로 추가합니다(기존 이력을 덮어쓰지 않음). " +
                    "OAuth2 회원은 가입 시점에 별도 동의 단계가 없으므로 로그인 이후 이 API로 최초 동의를 " +
                    "남기고, 이미 가입된 회원(로컬/OAuth2 공통)의 마케팅 정보 수신동의 재동의·철회에도 " +
                    "재사용됩니다. 로컬 회원가입 시점의 필수 약관 동의는 POST /api/member/request/signUp의 " +
                    "consents로 함께 제출하며, 이 API는 필수 항목 검증을 하지 않습니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "기록 성공")
    @PostMapping("/consent")
    public ResponseEntity<Void> recordConsents(@RequestBody @Valid ConsentRecordRequest request) {
        memberService.recordConsents(request.getConsents());
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "약관 동의 이력 조회",
            description = "로그인한 회원의 약관 동의 이력 전체를 최신순으로 반환합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = ConsentHistoryResponse.class)))
    @GetMapping("/consent")
    public ResponseEntity<ConsentHistoryResponse> getConsentHistory() {
        return ResponseEntity.ok(memberService.getConsentHistory());
    }
}

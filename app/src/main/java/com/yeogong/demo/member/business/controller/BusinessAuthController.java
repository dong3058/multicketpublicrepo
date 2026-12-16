package com.yeogong.demo.member.business.controller;

import com.yeogong.demo.member.business.dto.AccountVerificationConfirmRequest;
import com.yeogong.demo.member.business.dto.BusinessAuthRequest;
import com.yeogong.demo.member.business.dto.BusinessAuthSubmitResult;
import com.yeogong.demo.member.business.service.BusinessAuthService;
import com.yeogong.demo.member.business.service.BusinessAuthService.CompletionResult;
import com.yeogong.demo.member.dto.BusinessAuthSummary;
import com.yeogong.demo.payment.service.IniServiceAvailabilityGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * creator 계좌/파트너 인증 API.
 *
 * <p><b>임시 조치(task.md, "KG이니시스 API 임시 비활성화" 항목):</b> {@link #submit}/{@link #update}/
 * {@link #confirmVerification} 3개 — 실제로 KG이니시스 계좌인증(acctchk)/AML "정보등록" API를 호출하는
 * 엔드포인트만 — 진입 즉시 {@link IniServiceAvailabilityGuard#assertAvailable}로 막아뒀다. {@link #getMine}은
 * 로컬 DB만 조회하고 KG이니시스를 호출하지 않으므로 막지 않았다. 창작자 계좌 인증 완료 게이트
 * ({@code @RequireBusinessAuth}, 공연 등록 등에서 씀)는 이 차단과 별개로
 * {@code Member.businessAuthCompleted}를 신규 <b>creator</b> 회원 기본값과 기존 creator
 * 마이그레이션 둘 다 {@code true}로 고정해 계속 정상 동작한다 — 이 컨트롤러가 막혀 있어도 이미
 * 완료된 것으로 취급하는 것뿐이다(AUDIENCE/MASTER는 이 플래그와 이 게이트 어느 쪽도 해당 없어
 * 여전히 {@code false}로 생성된다).</p>
 */
@Tag(name = "BusinessAuth", description = "creator 계좌/파트너 인증 API")
@RestController
@RequestMapping("/business-auth")
@RequiredArgsConstructor
public class BusinessAuthController {

    private final BusinessAuthService businessAuthService;
    private final IniServiceAvailabilityGuard iniServiceAvailabilityGuard;

    @Operation(summary = "내 계좌 인증 조회",
            description = "creator 전용 — 현재 로그인한 회원의 계좌 인증 정보(계좌 예금주명·계좌번호(마스킹)·" +
                    "은행코드)를 반환한다. 아직 계좌 인증을 제출하지 않았으면 본문이 null이다(오류 아님).",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = BusinessAuthSummary.class)))
    @GetMapping
    public ResponseEntity<BusinessAuthSummary> getMine() {
        return ResponseEntity.ok(businessAuthService.getMine());
    }

    @Operation(summary = "계좌 인증 신규 제출(mTxid 발급)",
            description = "creator 전용(대학교 이메일 등 화이트리스트 가입 여부와 무관하게 creator 전체) — " +
                    "본인인증(POST /api/member/auth/check)을 먼저 완료해 생년월일·실명이 확보된 상태여야 " +
                    "한다. 예금주명은 요청 필드로 받지 않으며, 본인인증된 실명이 그대로 계좌 소유주명으로 " +
                    "쓰인다(타인 명의 계좌 등록 자체가 불가능하다). 이 호출만으로는 계좌 인증이 완료되지 " +
                    "않는다 — 응답의 mTxid를 KG이니시스 계좌인증(acctchk) STEP1 요청의 가맹점 트랜잭션 " +
                    "ID로 그대로 써서 팝업 인증(STEP1~2)을 진행해야 하고(프론트엔드/앱 자체 처리), 그 " +
                    "결과(authReqUrl/txid)를 POST /api/business-auth/verification/confirm으로 넘겨야 " +
                    "실제로 정산 파트너가 등록된다(원천징수 비대상자 NonWhtPayer 유형). 이미 등록된 " +
                    "회원이 다시 호출하면 예외가 발생한다 — 재등록(수정)은 반드시 PATCH를 이용해야 " +
                    "한다. creator가 아니면 예외가 발생한다. " +
                    "**현재 KG이니시스 API 임시 비활성화(task.md)로 인해 호출 즉시 503으로 막혀 있다** " +
                    "— 실제 제출 로직(BusinessAuthService.initiateSubmit) 자체는 그대로 남아 있어, " +
                    "가드만 해제하면 바로 복구된다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "요청 접수 — verificationRequired로 STEP1~2 필요 여부 확인",
            content = @Content(schema = @Schema(implementation = BusinessAuthSubmitResult.class)))
    @ApiResponse(responseCode = "503", description = "KG이니시스 API 임시 비활성화 — 항상 이 응답")
    @PostMapping
    public ResponseEntity<BusinessAuthSubmitResult> submit(@RequestBody @Valid BusinessAuthRequest request) {
        iniServiceAvailabilityGuard.assertAvailable();
        return ResponseEntity.ok(businessAuthService.initiateSubmit(request));
    }

    @Operation(summary = "계좌 인증 수정(계좌·은행코드 변경 시 mTxid 발급)",
            description = "creator 전용 — 이미 등록된 계좌 인증이 있어야 한다. 값을 보내면 전체 필드가 " +
                    "필수이다(예금주명 제외 — 본인인증된 실명이 그대로 쓰인다). 계좌번호·은행코드가 실제로 " +
                    "바뀐 경우에만 mTxid가 발급되어 계좌인증(acctchk) STEP1~2가 필요하다 — 바뀌지 " +
                    "않았으면(예: 파트너명만 변경) 재인증 없이 이 호출에서 즉시 반영되고 summary로 최신 " +
                    "상태가 내려온다. " +
                    "**현재 KG이니시스 API 임시 비활성화(task.md)로 인해 호출 즉시 503으로 막혀 있다** " +
                    "— 실제 수정 로직(BusinessAuthService.initiateUpdate) 자체는 그대로 남아 있어, " +
                    "가드만 해제하면 바로 복구된다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "요청 접수 — verificationRequired로 STEP1~2 필요 여부 확인",
            content = @Content(schema = @Schema(implementation = BusinessAuthSubmitResult.class)))
    @ApiResponse(responseCode = "503", description = "KG이니시스 API 임시 비활성화 — 항상 이 응답")
    @PatchMapping
    public ResponseEntity<BusinessAuthSubmitResult> update(@RequestBody @Valid BusinessAuthRequest request) {
        iniServiceAvailabilityGuard.assertAvailable();
        return ResponseEntity.ok(businessAuthService.initiateUpdate(request));
    }

    @Operation(summary = "계좌 인증 확인(STEP3/4 결과조회 요청)",
            description = "creator 전용 — 프론트엔드/앱이 KG이니시스 계좌인증(acctchk) STEP1~2를 자체적으로 " +
                    "끝낸 뒤, 그 결과(authReqUrl/txid)와 앞서 발급받은 mTxid를 이 API로 넘긴다. 서버가 " +
                    "STEP3(결과조회 요청)/STEP4(결과조회 응답)를 대신 수행해 최종 확인한 뒤에야 " +
                    "BusinessAuth 저장 + 정산 파트너 등록/수정이 반영된다. 대기 세션이 만료됐거나(10분 " +
                    "초과) 이미 소비됐으면, 또는 결과조회가 실패했으면 예외가 발생한다. " +
                    "**현재 KG이니시스 API 임시 비활성화(task.md)로 인해 호출 즉시 503으로 막혀 있다** " +
                    "— 실제 결과조회 로직(BusinessAuthService.confirmVerification) 자체는 그대로 남아 " +
                    "있어, 가드만 해제하면 바로 복구된다(애초에 이 API에 도달하려면 submit/update에서 " +
                    "먼저 mTxid를 받아야 하는데 그 단계부터 막혀 있다).",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "계좌 인증 확인 성공 — 최신 상태",
            content = @Content(schema = @Schema(implementation = BusinessAuthSummary.class)))
    @ApiResponse(responseCode = "503", description = "KG이니시스 API 임시 비활성화 — 항상 이 응답")
    @PostMapping("/verification/confirm")
    public ResponseEntity<BusinessAuthSummary> confirmVerification(
            @RequestBody @Valid AccountVerificationConfirmRequest request) {
        iniServiceAvailabilityGuard.assertAvailable();
        CompletionResult result = businessAuthService.confirmVerification(
                request.mTxid(), request.authReqUrl(), request.txid());
        if (result != CompletionResult.SUCCESS) {
            throw new IllegalArgumentException(switch (result) {
                case EXPIRED_OR_DUPLICATE -> "계좌 인증 대기 세션이 만료되었거나 이미 처리되었습니다.";
                case FAILED -> "계좌 인증 결과조회에 실패했습니다.";
                case SUCCESS -> throw new IllegalStateException("unreachable");
            });
        }
        return ResponseEntity.ok(businessAuthService.getMine());
    }
}

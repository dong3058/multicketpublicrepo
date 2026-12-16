package com.yeogong.demo.mail.controller;

import com.yeogong.demo.mail.domain.MailSendRequest;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.mail.domain.MailVerifyRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Mail", description = "이메일 인증 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/mail")
public class MailController {

    private final MailService mailService;

    @Operation(summary = "인증 코드 발송", description = "이메일로 인증 코드를 발송합니다. 회원가입·비밀번호 재설정·동결 해제 전에 호출합니다. " +
            "동결(FROZEN) 계정에 보낸 코드는 POST /mail/unFrozen에서만 쓸 수 있고, /mail/verify에 쓰면 403입니다. " +
            "동결 계정이 로그인을 시도하면 이 API를 부르지 않아도 인증 메일이 자동 발송됩니다. " +
            "동결 계정은 유효한 코드(10분)가 남아 있거나 1시간 안에 5회 발송했으면 메일을 새로 보내지 않지만, " +
            "그 경우에도 똑같이 200으로 응답합니다.")
    @ApiResponse(responseCode = "200", description = "발송 성공")
    @PostMapping("/send")
    public ResponseEntity<Void> send(@RequestBody @Valid MailSendRequest request) {
        mailService.sendRequestedAuthCode(request.getEmail());
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "인증 코드 검증", description = "이메일로 수신한 인증 코드를 검증합니다. 인증 성공 시 Redis에 " +
            "인증 완료 상태가 저장됩니다. forPasswordReset=true로 호출하면 비밀번호 재설정(POST " +
            "/api/member/password/reset) 전용 플래그가 저장되며, 회원가입·이메일 변경이 쓰는 플래그와는 " +
            "서로 소비되지 않습니다.")
    @ApiResponse(responseCode = "200", description = "인증 성공")
    @ApiResponse(responseCode = "400", description = "인증 코드 불일치/만료. forPasswordReset=true면 메시지에 남은 기회가 표시됨")
    @ApiResponse(responseCode = "403", description = "동결(FROZEN) 계정 — 동결 해제(POST /mail/unFrozen)만 가능")
    @ApiResponse(responseCode = "423", description = "forPasswordReset=true에서 인증 5회 실패 — 계정이 동결(FROZEN)되고 인증코드/실패 카운터가 모두 삭제됨. POST /mail/unFrozen으로 해제")
    @PostMapping("/verify")
    public ResponseEntity<Void> verify(@RequestBody @Valid MailVerifyRequest request) {
        if (request.isForPasswordReset()) {
            mailService.checkAuthCodeForPasswordReset(request.getEmail(), request.getAuthCode());
        } else {
            mailService.checkAuthCode(request.getEmail(), request.getAuthCode());
        }
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "계정 정지 해제", description = "인증 코드 일치 시 FROZEN 상태의 계정을 COMPLETE 상태로 전환합니다. " +
            "FROZEN 상태가 아닌 계정(PENDING/COMPLETE/BANNED)에 대해 호출하면 400입니다. " +
            "동결은 로그인 또는 비밀번호 재설정 인증 5회 실패로 생기며, 코드는 동결 계정이 로그인할 때 자동 발송되거나 " +
            "POST /mail/send로 받은 것을 씁니다. 해제 후에는 기존 세션이 모두 삭제되어 있으므로 다시 로그인해야 합니다. " +
            "인증코드를 5회 잘못 입력하면 코드가 폐기되어, 메일을 다시 요청해 새 코드로 시도해야 합니다.")
    @ApiResponse(responseCode = "200", description = "계정 동결 해제 성공")
    @ApiResponse(responseCode = "400", description = "인증 코드 불일치(남은 횟수 포함)/만료/5회 실패로 폐기, 또는 FROZEN 상태가 아닌 계정")
    @ApiResponse(responseCode = "404", description = "존재하지 않는 회원")
    @PostMapping("/unFrozen")
    public ResponseEntity<Void> unFrozen(@RequestBody @Valid MailVerifyRequest request) {
        mailService.unFrozenUser(request.getEmail(), request.getAuthCode());
        return ResponseEntity.ok().build();
    }
}

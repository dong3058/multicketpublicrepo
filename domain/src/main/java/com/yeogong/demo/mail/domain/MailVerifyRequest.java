package com.yeogong.demo.mail.domain;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "이메일 인증 코드 검증 요청")
public class MailVerifyRequest {

    @NotBlank
    @Email
    @Schema(description = "인증 코드를 수신한 이메일 주소", example = "user@example.com")
    private String email;

    @NotBlank
    @Schema(description = "이메일로 수신한 6자리 인증 코드", example = "123456")
    private String authCode;

    @Schema(description = "true면 비밀번호 재설정 전용 인증완료 플래그를 저장합니다. 기본값 false는 " +
            "회원가입/이메일 변경이 공유하는 인증완료 플래그를 저장합니다 — 두 플래그는 서로 소비되지 않습니다.",
            defaultValue = "false")
    private boolean forPasswordReset;
}
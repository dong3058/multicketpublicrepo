package com.yeogong.demo.member.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "비밀번호 재설정 요청. 호출 전에 같은 이메일로 POST /mail/send(인증 코드 발송) " +
        "→ POST /mail/verify(인증)를 먼저 완료해야 합니다. " +
        "비밀번호는 Redis 회원 정보 캐시가 참조하지 않는 필드라 처리 후 캐시 즉시 갱신은 호출되지 않습니다.")
public record PasswordResetRequest(
        @NotBlank @Email
        @Schema(description = "비밀번호를 재설정할 이메일 (사전에 /mail/verify로 인증 완료 필요)", example = "user@example.com")
        String email,

        @NotBlank @Size(min = 8)
        @Schema(description = "새로 설정할 비밀번호 (8자 이상)", example = "newPassword123!")
        String newPassword
) {}

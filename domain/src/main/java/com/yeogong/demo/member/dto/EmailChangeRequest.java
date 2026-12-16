package com.yeogong.demo.member.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "계정 이메일 변경 요청. 호출 전에 새 이메일로 POST /mail/send(인증 코드 발송) " +
        "→ POST /mail/verify(인증)를 먼저 완료해야 합니다.")
public class EmailChangeRequest {

    @NotBlank
    @Email
    @Schema(description = "변경할 새 이메일 (사전에 /mail/verify로 인증 완료 필요)", example = "new@example.com")
    private String newEmail;
}

package com.yeogong.demo.mail.domain;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "이메일 인증 코드 발송 요청")
public class MailSendRequest {

    @NotBlank
    @Email
    @Schema(description = "인증 코드를 수신할 이메일 주소", example = "user@example.com")
    private String email;
}

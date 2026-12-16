package com.yeogong.demo.member.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "로그인 요청")
public record MemberLoginRequest(
        @NotBlank @Email
        @Schema(description = "로그인 이메일", example = "test-admin@yeogong.com")
        String mail,
        @NotBlank
        @Schema(description = "비밀번호", example = "Test1234!")
        String password
) {}

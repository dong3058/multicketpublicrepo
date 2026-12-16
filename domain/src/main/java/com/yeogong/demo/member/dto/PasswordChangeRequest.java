package com.yeogong.demo.member.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "로그인한 회원의 비밀번호 변경 요청. 이메일 인증 없이 현재 비밀번호 확인만으로 바로 변경합니다. " +
        "비밀번호는 Redis 회원 정보 캐시가 참조하지 않는 필드라 처리 후 캐시 즉시 갱신은 호출되지 않습니다.")
public record PasswordChangeRequest(
        @NotBlank
        @Schema(description = "현재 비밀번호", example = "oldPassword123!")
        String currentPassword,

        @NotBlank @Size(min = 8)
        @Schema(description = "새로 설정할 비밀번호 (8자 이상)", example = "newPassword123!")
        String newPassword,

        @Schema(description = "앱 전용 — 현재 기기의 refresh 토큰. 현재 비밀번호를 5회 틀리면 이 토큰의 세션만 " +
                "로그아웃한다. 웹은 생략하면 refresh 쿠키를 쓴다.", nullable = true)
        String refreshToken
) {}

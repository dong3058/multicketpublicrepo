package com.yeogong.demo.member.dto;

import com.yeogong.demo.member.domain.AuthPurpose;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "본인인증 요청 — purpose를 비우면 일반 본인인증(IDENTITY)으로 처리된다")
public record AuthRequestRequest(

        @Schema(description = "IDENTITY(본인인증, 기본값, 로그인 필요, 창작자/관리자만 가능) | EMAIL_FIND(이메일 찾기, 로그인 불필요)")
        AuthPurpose purpose
) {}

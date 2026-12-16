package com.yeogong.demo.member.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "인증 진행 결과 — 이메일 찾기(EMAIL_FIND)일 때만 email이 채워지고, " +
        "그 외(일반 본인인증/사업자 인증)에는 null이다")
public record AuthCheckResponse(
        String email
) {
    public static AuthCheckResponse empty() {
        return new AuthCheckResponse(null);
    }
}

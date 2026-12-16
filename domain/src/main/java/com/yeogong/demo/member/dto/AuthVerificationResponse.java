package com.yeogong.demo.member.dto;

public record AuthVerificationResponse(
        Long memberId,
        String identityVerificationId
) {}

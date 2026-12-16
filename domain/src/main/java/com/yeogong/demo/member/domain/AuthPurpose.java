package com.yeogong.demo.member.domain;

/**
 * /api/member/auth/request, /api/member/auth/check가 어떤 목적으로 호출됐는지 구분한다.
 * 두 경로 모두 이 값 하나로 분기하며, API 경로 자체는 늘리지 않는다.
 */
public enum AuthPurpose {
    /** 일반 본인인증(회원가입 상태 갱신) — 로그인 필요. */
    IDENTITY,
    /** 이메일 찾기 — 로그인 없이 CI로 회원 이메일을 조회. */
    EMAIL_FIND
}

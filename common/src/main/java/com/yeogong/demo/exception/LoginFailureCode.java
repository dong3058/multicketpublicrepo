package com.yeogong.demo.exception;

/**
 * 로컬 로그인({@code POST /member/request/login}) 실패 시 클라이언트가 안내 화면을 분기할 수 있도록
 * 응답 envelope(data)에 함께 싣는 기계 판독용 코드. {@link NonMemberException}/{@link MailAuthError}가
 * 이 값을 선택적으로 들고 다니다가, {@code LoginFilter#unsuccessfulAuthentication}이 응답에 실어준다
 * (task.md 4-1 — 예전엔 네 경우 전부 메시지만 다르고 코드가 없어 클라이언트가 문자열 비교로
 * 화면을 분기해야 했다).
 */
public enum LoginFailureCode {
    /** 이메일이 존재하지 않거나, 탈퇴했거나, 이 이메일이 LOCAL이 아닌 다른 로그인 방식으로 가입된 경우. */
    MEMBER_NOT_FOUND,
    /** 창작자 가입 승인 대기 중(MemberStatus.PENDING). */
    MEMBER_PENDING,
    /** 휴면(MemberStatus.FROZEN) — 메일 인증코드가 발급되었다(유효한 코드가 남아 있거나 시간당 발송 한도를 넘었으면 새로 보내지 않는다). */
    MEMBER_FROZEN,
    /** 정지(MemberStatus.BANNED). */
    MEMBER_BANNED,
    /** 이메일 인증이 아직 완료되지 않음 — 메일 인증코드가 재발급되었다. */
    EMAIL_NOT_VERIFIED
}

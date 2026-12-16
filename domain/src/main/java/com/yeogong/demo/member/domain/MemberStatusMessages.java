package com.yeogong.demo.member.domain;

/**
 * {@link MemberStatus}가 COMPLETE가 아닐 때 클라이언트에 보여줄 메시지 — {@code JwtAuthFilter}(access
 * 토큰 검증)와 {@code TokenRefreshService}(refresh 기반 재발급) 양쪽에서 동일한 문구를 써야 해서
 * 공용 유틸로 뺐다.
 */
public final class MemberStatusMessages {

    private MemberStatusMessages() {
    }

    public static String resolve(MemberStatus status) {
        if (status == null) return "계정 상태를 확인할 수 없습니다. 관리자에게 문의하세요.";
        return switch (status) {
            case PENDING -> "계정이 처리 중입니다. 잠시 후 다시 시도하거나 관리자에게 문의하세요.";
            case FROZEN -> "로그인 또는 비밀번호 재설정 실패로 동결 처리된 계정입니다. 가입한 이메일로 인증하면 동결을 해제할 수 있습니다.";
            case BANNED -> "계정이 정지되었습니다. 관리자에게 문의하세요.";
            default -> "계정 상태가 정상이 아닙니다. 관리자에게 문의하세요.";
        };
    }
}

package com.yeogong.demo.member.domain;

/**
 * {@link MemberStatus} 상태 전이를 일으키는 이벤트. 가입 시 초기 상태 결정(예: creator 이메일가입 →
 * PENDING, 화이트리스트/일반 관객 → COMPLETE)은 이 FSM이 관여하지 않는 별도 로직이다
 * ({@code MemberService#create}, {@code CustomOAuth2Service} 참고). 가입 거절은 상태 전이가 아니라
 * 회원 row 삭제로 처리하므로 이벤트로 존재하지 않는다.
 */
public enum MemberEvent {
    /** PENDING → COMPLETE : creator 가입 심사 승인 */
    APPROVE,
    /** COMPLETE → FROZEN : 이상거래/신고/로그인 실패 초과 등으로 동결 */
    FREEZE,
    /** FROZEN → COMPLETE : 본인인증 등으로 동결 해제 */
    UNFREEZE,
    /** COMPLETE, FROZEN → BANNED : 영구 정지 (BANNED는 종료 상태) */
    BAN,
    /** COMPLETE → DELETED : 회원 탈퇴. JwtAuthFilter가 COMPLETE가 아닌 회원의 인증 API 접근을 이미 막고
     *  있어 탈퇴는 COMPLETE에서만 발생한다. DELETED는 MQ 후처리가 member row를 하드 삭제하기 전까지의
     *  중간 상태라 되돌리는 이벤트가 없다 — 탈퇴 후 재로그인은 신규 가입으로 처리된다
     *  ({@code MemberWithdrawalCleanupService} 참고). */
    DELETE
}

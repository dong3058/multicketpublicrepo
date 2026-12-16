package com.yeogong.demo.member.domain;

/**
 * 회원 상태. 전이 규칙은 {@code MemberStateMachineConfig} 참고.
 *
 * <p>{@code DELETED}는 과거 별도 {@code member.deleted}(BOOLEAN) soft-delete 컬럼으로 표현되던
 * 탈퇴 여부를 이 상태 머신의 종료 상태로 편입한 것이다({@code 028-consolidate-member-deleted-into-status.sql}).
 * {@code BANNED}이면서 {@code deleted=true} 같은, 원래 존재할 수 없어야 할 조합이 코드상 막혀있지 않던
 * 문제를 없애기 위해서였다. 탈퇴 여부는 이제 {@code Member.isDeleted()}(= {@code memberStatus == DELETED})로만
 * 판단한다. 지금은 탈퇴 요청부터 MQ 후처리가 member row를 하드 삭제하기 전까지만 머무는 중간 상태다.</p>
 */
public enum MemberStatus {
    PENDING, COMPLETE, FROZEN, BANNED, DELETED
}

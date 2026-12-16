package com.yeogong.demo.redis.dto;


import com.yeogong.demo.member.port.MemberAuthStore;/**
 * {@code RedisUserInfoService#attachFcmToken}의 결과.
 *
 * @param sessionFound 요청한 refreshToken이 그 회원의 살아있는 세션 리스트에 실제로 있었는지 —
 *                      false면 로그아웃/만료/다른 세션의 refreshToken을 잘못 보낸 것이라 아무 것도
 *                      갱신되지 않았다는 뜻이다.
 * @param ownershipTransferred 이 fcmToken이 직전까지 다른 회원(또는 같은 회원의 다른 세션) 소유였다가
 *                             이번 호출로 소유권이 넘어왔는지 — {@code FcmToken} DB 장부의
 *                             {@code ownershipTransferredAt} 갱신 여부를 결정하는 데 쓰인다.
 */
public record FcmAttachResult(boolean sessionFound, boolean ownershipTransferred) {
}

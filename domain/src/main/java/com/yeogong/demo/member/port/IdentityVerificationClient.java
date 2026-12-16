package com.yeogong.demo.member.port;

import com.yeogong.demo.member.dto.IdentityVerificationResponse;

/**
 * PortOne 본인인증 결과 단건조회 out port — 외부 HTTP 호출은 infra의 구현체가 맡는다.
 * 조회 결과가 없으면 null을 돌려주고, VERIFIED 여부 판단은 호출부(서비스)가 한다.
 */
public interface IdentityVerificationClient {

    IdentityVerificationResponse fetch(String identityVerificationId);
}

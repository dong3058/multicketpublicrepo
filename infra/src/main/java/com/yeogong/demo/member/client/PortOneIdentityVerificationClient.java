package com.yeogong.demo.member.client;

import com.yeogong.demo.member.dto.IdentityVerificationResponse;
import com.yeogong.demo.member.port.IdentityVerificationClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * {@link IdentityVerificationClient}의 PortOne 구현 — {@code GET /identity-verifications/{id}}.
 * Authorization 헤더는 {@code PortOneConfig#authClient}의 인터셉터가 붙인다.
 */
@Component
public class PortOneIdentityVerificationClient implements IdentityVerificationClient {

    static final String PORTONE_IDENTITY_VERIFICATION_URL = "https://api.portone.io/identity-verifications/";

    private final RestTemplate authClient;

    public PortOneIdentityVerificationClient(@Qualifier("authClient") RestTemplate authClient) {
        this.authClient = authClient;
    }

    @Override
    public IdentityVerificationResponse fetch(String identityVerificationId) {
        return authClient.getForObject(
                PORTONE_IDENTITY_VERIFICATION_URL + identityVerificationId, IdentityVerificationResponse.class);
    }
}

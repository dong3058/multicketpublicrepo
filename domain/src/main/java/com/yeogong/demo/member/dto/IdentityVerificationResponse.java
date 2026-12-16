package com.yeogong.demo.member.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record IdentityVerificationResponse(
        String status,                        // "VERIFIED" 등
        VerifiedCustomer verifiedCustomer
) { }

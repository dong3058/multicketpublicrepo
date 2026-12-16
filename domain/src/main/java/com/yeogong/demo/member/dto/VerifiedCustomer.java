package com.yeogong.demo.member.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record VerifiedCustomer(    String ci,
                                   String di,
                                   String name,
                                   String gender,        // "MALE" | "FEMALE"
                                   String birthDate,     // "YYYY-MM-DD"
                                   String operator,      // 통신사
                                   String phoneNumber,
                                   Boolean isForeigner) {}

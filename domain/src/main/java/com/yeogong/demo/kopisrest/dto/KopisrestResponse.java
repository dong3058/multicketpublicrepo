package com.yeogong.demo.kopisrest.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** kopisrest 응답 — 그 외 echo 필드(totCnt 등)는 로직에 쓰지 않아 무시한다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record KopisrestResponse(String statusCode, String statusMsg) {
}

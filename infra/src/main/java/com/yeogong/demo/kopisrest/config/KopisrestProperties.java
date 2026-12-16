package com.yeogong.demo.kopisrest.config;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * kopisrest 요청 envelope 공통 필드 — accessKey/기관코드는 예술경영지원센터 발급 전이라 비어 있다
 * ({@link KopisrestConfig} 참고).
 */
@Getter
@Component
public class KopisrestProperties {

    // 필요 환경변수: KOPISREST_ACCESS_KEY (44자리)
    @Value("${kopisrest.access-key:}")
    private String accessKey;

    // 필요 환경변수: KOPISREST_BSNM_CODE (전송기관 코드, 최대 8자리)
    @Value("${kopisrest.bsnm-code:}")
    private String bsnmCode;

    // 필요 환경변수: KOPISREST_BSNM_NAME (전송기관명, 최대 50자리)
    @Value("${kopisrest.bsnm-name:}")
    private String bsnmName;
}

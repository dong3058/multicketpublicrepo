package com.yeogong.demo.kopisrest.config;

import com.yeogong.demo.kopisrest.client.KopisrestClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

/**
 * kopisrest(공연예술통합전산망 수신용 Web서비스, kopisDev.pdf) 연동 설정.
 *
 * <p>개발/운영 도메인·포트가 다르고(kopisDev.pdf 1.2절: 개발 180.210.79.29:9999, 운영 9000),
 * accessKey/기관코드는 예술경영지원센터에 방화벽 오픈 신청 후 발급받는 값이라 지금은 비어 있다
 * ({@code iniAml}과 동일하게 전부 환경변수로 분리, {@code IniAmlConfig} 패턴 참고).</p>
 *
 * <p>기존 {@code kopis.*}(공연정보를 받아오는 OpenAPI, GET/XML) 설정과는 완전히 다른 별도 연동이다 —
 * 혼동하지 말 것.</p>
 */
@Configuration
public class KopisrestConfig {

    // 필요 환경변수: KOPISREST_BASE_URL (미설정 시 개발서버 사용 — application-test.yaml처럼
    // 이 키 자체가 없는 프로파일에서도 컨텍스트가 뜨도록 코드 레벨 기본값을 둔다)
    @Value("${kopisrest.base-url:http://180.210.79.29:9999}")
    private String baseUrl;

    @Bean
    public KopisrestClient kopisrestClient() {
        return new KopisrestClient(new RestTemplate(), baseUrl);
    }
}

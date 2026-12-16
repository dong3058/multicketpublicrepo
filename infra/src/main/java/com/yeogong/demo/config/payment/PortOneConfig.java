package com.yeogong.demo.config.payment;


import io.portone.sdk.server.auth.AuthClient;
import io.portone.sdk.server.payment.PaymentClient;
import io.portone.sdk.server.webhook.WebhookVerifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.parameters.P;
import org.springframework.web.client.RestTemplate;

@Configuration
public class PortOneConfig {


    @Value("${portOne.webHookKey}")
    private String webHookKey;

    /** 결제(PaymentClient) 전용 스토어/키. */
    @Value("${portOne.payment.storeId}")
    private String paymentStoreId;
    @Value("${portOne.payment.secretKey}")
    private String paymentSecretKey;

    /** 본인인증(identity-verifications 단건조회) 전용 키 — storeId는 쓰지 않는다. */
    @Value("${portOne.identity.secretKey}")
    private String identitySecretKey;

    /** 플랫폼(계좌 실소유주 확인/파트너 등록/정산 이체) 공용 스토어/키. */
    @Value("${portOne.platform.storeId}")
    private String platformStoreId;
    @Value("${portOne.platform.secretKey}")
    private String platformSecretKey;

    @Bean(destroyMethod ="close")
    public PaymentClient iamportClient(){
        return new PaymentClient(platformSecretKey, "https://api.portone.io", platformStoreId);
    }
    @Bean
    public WebhookVerifier webhookVerifier(){
        return new WebhookVerifier(webHookKey);
    }

    // 플랫폼 파트너 등록/조회(PartnerClient), 계좌 실소유주 확인(AccountClient), 정산 수기이체
    // (TransferClient) 빈은 더 이상 없다 — 전부 KG이니시스 AML HTTP API로 교체되었다
    // (com.yeogong.demo.config.payment.IniAmlConfig, com.yeogong.demo.payment.service.PlatformPartnerClientService/
    // PlatformTransferClientService 참고, task.md 1번/3번). 결제(PaymentClient)만 이번 교체 대상이
    // 아니라 여전히 PortOne을 그대로 사용한다.

    /**
     * 본인인증 결과 단건조회 API({@code GET /identity-verifications/{id}}) 전용 클라이언트 —
     * {@link com.yeogong.demo.member.client.PortOneIdentityVerificationClient}가 사용한다. PortOne API는 Authorization
     * 헤더(secretKey)가 없으면 401을 반환하므로 인터셉터로 매 요청에 붙여준다.
     */
    @Bean
    public RestTemplate authClient(){
        RestTemplate restTemplate = new RestTemplate();
        restTemplate.getInterceptors().add((request, body, execution) -> {
            request.getHeaders().add(HttpHeaders.AUTHORIZATION, "PortOne " + platformSecretKey);
            return execution.execute(request, body);
        });
        return restTemplate;
    }
}

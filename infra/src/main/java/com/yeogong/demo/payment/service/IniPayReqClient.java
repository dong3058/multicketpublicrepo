package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.exception.IniPayReqApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;


/**
 * KG이니시스 AML "지급요청"(POST {@code /rest/api/openmall/payreq}) 저수준 HTTP 클라이언트 — SDK 없이
 * {@link RestTemplate}로 직접 호출한다. (https://manual.inicis.com/iniweb/opmall_aml.html #req)
 *
 * <p>지급요청은 응답 code를 해석하지 않고 그대로 돌려준다 — SB01(접수)/EH06(중복)/그 외(거절)를 어떻게 다룰지는
 * 정산 상태 전이와 엮여 있어 {@link PlatformTransferClientService}가 정한다. 이 클래스가 예외를 던지는 건
 * 통신 자체가 실패해 접수 여부를 알 수 없는 경우뿐이다. "정보등록"({@link IniAmlPartnerClient})과 달리 Base64
 * 인코딩 대상 필드나 userHash가 없다.</p>
 */
@Slf4j
public class IniPayReqClient {

    private static final String PAYREQ_PATH = "/rest/api/openmall/payreq";

    private final RestTemplate restTemplate;
    private final String baseUrl;
    private final String mid;
    private final String apiKey;

    public IniPayReqClient(RestTemplate restTemplate, String baseUrl, String mid, String apiKey) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
        this.mid = mid;
        this.apiKey = apiKey;
    }

    /**
     * 지급요청 등록. 응답 code/msg를 그대로 돌려준다.
     *
     * @param requestId {@code X-Request-ID} 헤더에 그대로 실린다 — 같은 시도를 재전송할 때 같은 값이어야
     *                  이니시스가 중복 접수(EH06)로 걸러준다.
     * @throws IniPayReqApiException 통신 실패 또는 빈 응답 — 이니시스가 접수했는지 알 수 없다
     */
    IniPayReqResponse payReq(IniPayReqCommand command, String requestId) {
        IniPayReqRequest body = new IniPayReqRequest(
                mid,
                command.idMall(),
                command.dtPay(),
                command.amtSupply(),
                command.clService(),
                command.svcDmlCd(),
                command.svcType()
        );

        try {
            IniPayReqResponse response = restTemplate.postForObject(
                    baseUrl + PAYREQ_PATH, new HttpEntity<>(body, headers(requestId)), IniPayReqResponse.class);
            if (response == null) {
                throw new IniPayReqApiException("이니시스 지급요청 응답이 비어 있습니다. idMall=" + command.idMall());
            }
            return response;
        } catch (RestClientException e) {
            log.error("[IniPayReqClient] 지급요청 HTTP 호출 실패 — idMall={}, dtPay={}, reason={}",
                    command.idMall(), command.dtPay(), e.getMessage());
            throw new IniPayReqApiException("이니시스 지급요청 통신 중 오류가 발생했습니다. idMall=" + command.idMall(), e);
        }
    }

    private HttpHeaders headers(String requestId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.valueOf("application/json;charset=utf-8"));
        headers.add("X-Request-ID", requestId);
        headers.add("X-API-KEY", apiKey);
        return headers;
    }

    /// 지급요청 커맨드 — idMerchant(MID)는 이 클라이언트가 채우므로 여기 포함하지 않는다.
    record IniPayReqCommand(
            String idMall,
            String dtPay,
            String amtSupply,
            String clService,
            String svcDmlCd,
            String svcType
    ) {
    }

    /// 이니시스 지급요청 실제 요청 바디 — 필드명이 곧 API 스펙(idMerchant/idMall/... )이다.
    record IniPayReqRequest(
            String idMerchant,
            String idMall,
            String dtPay,
            String amtSupply,
            String clService,
            String svcDmlCd,
            String svcType
    ) {
    }

    record IniPayReqResponse(String code, String msg) {
    }

}

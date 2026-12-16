package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.exception.IniPayReqApiException;
import com.yeogong.demo.payment.service.IniPayReqClient.IniPayReqCommand;
import com.yeogong.demo.payment.service.IniPayReqClient.IniPayReqResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link IniPayReqClient} — 지급요청은 응답 code를 해석하지 않고 그대로 돌려주는지(통신 실패만 예외) 검증한다.
 */
@ExtendWith(MockitoExtension.class)
class IniPayReqClientTest {

    @Mock
    private RestTemplate restTemplate;

    private IniPayReqClient iniPayReqClient;

    private static final String BASE_URL = "https://api.inicis.test";
    private static final String MID = "testmid01";
    private static final String API_KEY = "test-api-key";
    private static final String REQUEST_ID = "settlement-transfer-42";

    @BeforeEach
    void setUp() {
        iniPayReqClient = new IniPayReqClient(restTemplate, BASE_URL, MID, API_KEY);
    }

    private IniPayReqCommand buildCommand() {
        return new IniPayReqCommand("7", "20260301", "10000", "0", "INS", "REQ");
    }

    @Nested
    @DisplayName("payReq — 지급요청")
    class PayReq {

        @Test
        @DisplayName("응답 code가 무엇이든(SB01/EH06/그 외) 해석하지 않고 그대로 돌려준다")
        void returnsResponseAsIs() {
            when(restTemplate.postForObject(eq(BASE_URL + "/rest/api/openmall/payreq"),
                    any(HttpEntity.class), eq(IniPayReqResponse.class)))
                    .thenReturn(new IniPayReqResponse("EH06", "중복"));

            IniPayReqResponse response = iniPayReqClient.payReq(buildCommand(), REQUEST_ID);

            assertThat(response.code()).isEqualTo("EH06");
        }

        @Test
        @DisplayName("X-Request-ID 헤더에 호출부가 넘긴 값이, X-API-KEY에 설정 키가 실린다")
        @SuppressWarnings("unchecked")
        void headersCarryRequestIdAndApiKey() {
            when(restTemplate.postForObject(anyString(), any(HttpEntity.class), eq(IniPayReqResponse.class)))
                    .thenReturn(new IniPayReqResponse("SB01", "정상"));

            iniPayReqClient.payReq(buildCommand(), REQUEST_ID);

            ArgumentCaptor<HttpEntity<?>> captor = ArgumentCaptor.forClass(HttpEntity.class);
            verify(restTemplate).postForObject(anyString(), captor.capture(), eq(IniPayReqResponse.class));
            HttpHeaders headers = captor.getValue().getHeaders();
            assertThat(headers.getFirst("X-Request-ID")).isEqualTo(REQUEST_ID);
            assertThat(headers.getFirst("X-API-KEY")).isEqualTo(API_KEY);
        }

        @Test
        @DisplayName("응답이 null이면 IniPayReqApiException을 던진다")
        void nullResponse_throws() {
            when(restTemplate.postForObject(anyString(), any(HttpEntity.class), eq(IniPayReqResponse.class)))
                    .thenReturn(null);

            assertThatThrownBy(() -> iniPayReqClient.payReq(buildCommand(), REQUEST_ID))
                    .isExactlyInstanceOf(IniPayReqApiException.class);
        }

        @Test
        @DisplayName("HTTP 통신 자체가 실패하면 IniPayReqApiException으로 감싸 던진다")
        void restClientException_wrapped() {
            ResourceAccessException networkFailure = new ResourceAccessException("연결 타임아웃");
            when(restTemplate.postForObject(anyString(), any(HttpEntity.class), eq(IniPayReqResponse.class)))
                    .thenThrow(networkFailure);

            assertThatThrownBy(() -> iniPayReqClient.payReq(buildCommand(), REQUEST_ID))
                    .isExactlyInstanceOf(IniPayReqApiException.class)
                    .hasCause(networkFailure);
        }
    }
}

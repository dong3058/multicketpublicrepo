package com.yeogong.demo.payment.service;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import com.yeogong.demo.payment.exception.IniAmlApiException;
import com.yeogong.demo.payment.service.IniAmlPartnerClient.IniAmlUpsertCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * {@link IniAmlPartnerClient} — 정보등록 응답을 원문으로 받아 해석하고, 실패하면 응답 내용(code·msg 또는 HTTP 상태·본문)을
 * 예외 메시지에 실어 MQ 재시도 소진 후 inbox_event.failure_reason에서도 원인을 볼 수 있는지 검증한다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("IniAmlPartnerClient — 정보등록 응답 해석")
class IniAmlPartnerClientTest {

    private static final String BASE_URL = "https://api.inicis.test";
    private static final String URL = BASE_URL + "/rest/api/openmall/upsert";

    @Mock
    private RestTemplate restTemplate;

    private IniAmlPartnerClient client;

    @BeforeEach
    void setUp() {
        client = new IniAmlPartnerClient(restTemplate, BASE_URL, "testmid01", "test-api-key");
    }

    private static IniAmlUpsertCommand command() {
        return new IniAmlUpsertCommand("7", "0", null, "여공 컴퍼니", "홍길동", "홍길동", "04",
                "110123456789", "01012345678", "creator@test.com", "19950803", "INS", "0");
    }

    private void respond(String body) {
        when(restTemplate.exchange(eq(URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>(body, HttpStatus.OK));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SA01", "SA02", "00"})
    @DisplayName("정상 code(SA01 등록·SA02 수정·00)면 응답을 돌려준다 — 모르는 필드가 더 와도 실패하지 않는다")
    void success(String code) {
        respond("{\"code\":\"" + code + "\",\"msg\":\"정상\",\"extra\":\"x\"}");

        assertThat(client.upsert(command()).code()).isEqualTo(code);
    }

    @Test
    @DisplayName("거절 code면 code·msg·idMall을 메시지에 실어 던진다")
    void rejected() {
        respond("{\"code\":\"02\",\"msg\":\"cd_bank invalid\"}");

        assertThatThrownBy(() -> client.upsert(command()))
                .isInstanceOf(IniAmlApiException.class)
                .hasMessageContaining("code=02")
                .hasMessageContaining("cd_bank invalid")
                .hasMessageContaining("idMall=7")
                .satisfies(e -> assertThat(((IniAmlApiException) e).resultCode()).isEqualTo("02"));
    }

    @Test
    @DisplayName("JSON이 아닌 본문(HTML 오류 페이지 등)은 원문을 메시지에 실어 던진다 — 응답 code는 없다")
    void unparsableBody() {
        respond("<html>Bad Gateway</html>");

        assertThatThrownBy(() -> client.upsert(command()))
                .isInstanceOf(IniAmlApiException.class)
                .hasMessageContaining("<html>Bad Gateway</html>")
                .satisfies(e -> assertThat(((IniAmlApiException) e).resultCode()).isNull());
    }

    @Test
    @DisplayName("4xx/5xx면 HTTP 상태와 응답 본문을 메시지에 실어 던진다")
    void httpError() {
        when(restTemplate.exchange(eq(URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.UNAUTHORIZED, "Unauthorized", null,
                        "{\"code\":\"01\",\"msg\":\"미등록 IP\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));

        assertThatThrownBy(() -> client.upsert(command()))
                .isInstanceOf(IniAmlApiException.class)
                .hasMessageContaining("status=401")
                .hasMessageContaining("미등록 IP");
    }

    @Test
    @DisplayName("응답을 받지 못한 통신 실패는 원인 메시지를 실어 던진다 — 응답 code는 없다")
    void communicationFailure() {
        when(restTemplate.exchange(eq(URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new ResourceAccessException("Read timed out"));

        assertThatThrownBy(() -> client.upsert(command()))
                .isInstanceOf(IniAmlApiException.class)
                .hasMessageContaining("Read timed out")
                .satisfies(e -> assertThat(((IniAmlApiException) e).resultCode()).isNull());
    }
}

package com.yeogong.demo.security.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.exception.SocialTokenExchangeException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 앱 SDK 방식(task.md 4번) — Android SDK가 {@code requestServerAuthCode(SERVER_CLIENT_ID, true)}로
 * 별도 발급받은 serverAuthCode를 서버가 구글 토큰 엔드포인트로 교환해 refresh_token을 얻는다.
 *
 * <p>구글은 serverAuthCode 교환에 "Web application" 타입 client만 요구할 뿐, 그 client가 브라우저
 * 리다이렉트 로그인({@code SecurityConfig}의 {@code registration.google.client-id/secret},
 * {@code GOOGLE_CLIENT_ID}/{@code GOOGLE_CLIENT_SECRET})과 같은 client여도 상관없다 — 브라우저
 * 리다이렉트가 이미 client-secret을 쓰고 있다는 것 자체가 Web application 타입이라는 뜻이라, 별도
 * client를 새로 발급하지 않고 같은 값을 재사용한다(관리할 시크릿을 늘리지 않기 위한 선택 — 분리하고
 * 싶으면 이 프로퍼티만 별도 값으로 바꿔주면 된다).</p>
 */
@Slf4j
@Component
public class GoogleTokenExchangeClient {

    private static final String TOKEN_URI = "https://oauth2.googleapis.com/token";

    private final ObjectMapper objectMapper;

    // 브라우저 리다이렉트 로그인과 동일한 registration 값을 그대로 재사용 — GOOGLE_SERVER_CLIENT_ID/SECRET
    // 같은 별도 환경변수를 새로 만들지 않는다.
    @Value("${spring.security.oauth2.client.registration.google.client-id}")
    private String serverClientId;

    @Value("${spring.security.oauth2.client.registration.google.client-secret}")
    private String serverClientSecret;

    public GoogleTokenExchangeClient(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record GoogleTokenResponse(String accessToken, String refreshToken, String idToken) {
    }

    public GoogleTokenResponse exchange(String serverAuthCode) {
        try {
            Map<String, Object> body = RestClient.create().post()
                    .uri(TOKEN_URI)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(buildForm(serverAuthCode))
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> {
                        String providerError = extractProviderError(readErrorBody(res));
                        log.warn("구글 인증 코드 교환 실패 - status: {}, error: {}", res.getStatusCode(), providerError);
                        throw new SocialTokenExchangeException("구글 인증 코드 교환에 실패했습니다",
                                exchangeFailureStatus(res.getStatusCode()), providerError);
                    })
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {
                    });
            if (body == null) {
                throw new SocialTokenExchangeException("구글 인증 코드 교환에 실패했습니다", HttpStatus.BAD_GATEWAY, null);
            }
            return new GoogleTokenResponse(
                    (String) body.get("access_token"),
                    (String) body.get("refresh_token"),
                    (String) body.get("id_token"));
        } catch (SocialTokenExchangeException e) {
            throw e;
        } catch (Exception e) {
            log.warn("구글 인증 코드 교환 중 예외 발생 - message: {}", e.getMessage(), e);
            throw new SocialTokenExchangeException("구글 인증 코드 교환에 실패했습니다", HttpStatus.BAD_GATEWAY, null);
        }
    }

    // provider가 4xx로 거부하면 우리 요청 자체가 잘못된 것(코드 만료·재사용 등)이라 400, 5xx거나
    // 판단할 수 없으면 provider 쪽 문제로 보고 502로 구분한다(task.md 4-2).
    private HttpStatus exchangeFailureStatus(HttpStatusCode providerStatus) {
        return providerStatus.is4xxClientError() ? HttpStatus.BAD_REQUEST : HttpStatus.BAD_GATEWAY;
    }

    // provider 에러 응답 본문에서 "error" 필드만 뽑아낸다 — 파싱에 실패하면 원본 문자열을 그대로 쓴다.
    private String extractProviderError(String rawBody) {
        try {
            Map<?, ?> parsed = objectMapper.readValue(rawBody, Map.class);
            Object error = parsed.get("error");
            return error != null ? error.toString() : rawBody;
        } catch (Exception e) {
            return rawBody;
        }
    }

    // provider 에러 응답 본문을 로깅용으로 읽어온다 — 읽기 자체가 실패해도(스트림 소진 등) 로깅 실패로
    // 인해 원래 예외(SocialTokenExchangeException) 처리가 막히면 안 되므로 예외를 삼키고 대체 문구를 남긴다.
    private String readErrorBody(ClientHttpResponse res) {
        try {
            return StreamUtils.copyToString(res.getBody(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "(응답 본문을 읽을 수 없음: " + e.getMessage() + ")";
        }
    }

    // redirect_uri는 빈 문자열 — serverAuthCode(설치형 앱 흐름)는 리다이렉트를 거치지 않으므로 구글이
    // redirect_uri 불일치 검증 자체를 하지 않는다(웹 브라우저 authorization_code grant와의 차이점).
    private MultiValueMap<String, String> buildForm(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("code", code);
        form.add("client_id", serverClientId);
        form.add("client_secret", serverClientSecret);
        form.add("redirect_uri", "");
        form.add("grant_type", "authorization_code");
        return form;
    }
}

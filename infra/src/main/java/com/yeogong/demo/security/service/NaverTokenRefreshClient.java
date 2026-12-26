package com.yeogong.demo.security.service;

import com.yeogong.demo.exception.NonMemberException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * 앱 SDK가 넘긴 네이버 refresh_token을 우리 client_id/secret으로 갱신해 access_token을 다시 받는다.
 *
 * <p>네이버의 토큰 검증 API({@code /v1/nid/verify})는 카카오의 app_id 같은 발급 앱 식별자를 돌려주지 않아
 * access_token만으로는 우리 앱용인지 알 수 없다. 갱신은 토큰이 발급된 앱의 client 정보로만 성공하므로,
 * 여기서 받은 access_token으로 사용자 정보를 조회하면 다른 앱의 토큰이 섞일 수 없다.</p>
 */
@Slf4j
@Component
public class NaverTokenRefreshClient {

    private static final String TOKEN_URI = "https://nid.naver.com/oauth2.0/token";
    private static final String FAILURE_MESSAGE = "네이버 토큰 검증에 실패했습니다";

    private final String clientId;
    private final String clientSecret;

    public NaverTokenRefreshClient(
            @Value("${spring.security.oauth2.client.registration.naver.client-id:}") String clientId,
            @Value("${spring.security.oauth2.client.registration.naver.client-secret:}") String clientSecret) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    public record NaverTokenResponse(String accessToken, String refreshToken) {
    }

    public NaverTokenResponse refresh(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new IllegalArgumentException("네이버 로그인에는 providerRefreshToken이 필요합니다");
        }
        Map<String, Object> body = RestClient.create().post()
                .uri(TOKEN_URI)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(buildForm(refreshToken))
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    log.warn("네이버 토큰 갱신 실패 - status: {}", res.getStatusCode());
                    throw new NonMemberException(FAILURE_MESSAGE);
                })
                .body(new ParameterizedTypeReference<Map<String, Object>>() {});
        return toTokenResponse(body, refreshToken);
    }

    // 패키지 접근 — 외부 호출 없이 응답 해석 규칙만 테스트할 수 있도록 가시성을 넓혀둔다.
    NaverTokenResponse toTokenResponse(Map<String, Object> body, String requestedRefreshToken) {
        // 네이버는 갱신을 거부할 때도 HTTP 200에 error 필드만 담아 줄 수 있어 access_token 유무로 판단한다.
        if (body == null || !(body.get("access_token") instanceof String accessToken) || accessToken.isBlank()) {
            log.warn("네이버 토큰 갱신 거부 - error: {}", body == null ? null : body.get("error"));
            throw new NonMemberException(FAILURE_MESSAGE);
        }
        // 갱신 응답에 새 refresh_token이 없으면 기존 값이 계속 유효하다.
        String refreshToken = body.get("refresh_token") instanceof String renewed && !renewed.isBlank()
                ? renewed
                : requestedRefreshToken;
        return new NaverTokenResponse(accessToken, refreshToken);
    }

    private MultiValueMap<String, String> buildForm(String refreshToken) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("refresh_token", refreshToken);
        return form;
    }
}

package com.yeogong.demo.security.service;

import com.yeogong.demo.exception.NonMemberException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * 앱 SDK가 넘긴 카카오 access_token이 우리 앱에 발급된 토큰인지 확인한다 — 사용자 정보 조회
 * ({@code /v2/user/me})는 다른 앱의 토큰으로도 성공하므로 그것만으로는 구분할 수 없다.
 */
@Slf4j
@Component
public class KakaoAppTokenVerifier {

    private static final String TOKEN_INFO_URI = "https://kapi.kakao.com/v1/user/access_token_info";
    private static final String FAILURE_MESSAGE = "카카오 토큰 검증에 실패했습니다";

    private final String appId;

    public KakaoAppTokenVerifier(@Value("${kakao.app-id:}") String appId) {
        this.appId = appId;
    }

    public void verify(String accessToken) {
        Map<String, Object> tokenInfo = RestClient.create().get()
                .uri(TOKEN_INFO_URI)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    log.warn("카카오 토큰 정보 조회 실패 - status: {}", res.getStatusCode());
                    throw new NonMemberException(FAILURE_MESSAGE);
                })
                .body(new ParameterizedTypeReference<Map<String, Object>>() {});
        assertIssuedForOurApp(tokenInfo);
    }

    // 패키지 접근 — 외부 호출 없이 앱 ID 비교 규칙만 테스트할 수 있도록 가시성을 넓혀둔다.
    void assertIssuedForOurApp(Map<String, Object> tokenInfo) {
        // 앱 ID가 설정되지 않았으면 통과시키지 않는다 — 설정 누락이 검증 생략으로 이어지면 안 된다.
        if (appId == null || appId.isBlank()) {
            log.error("kakao.app-id(KAKAO_APP_ID) 미설정 - 카카오 앱 로그인을 거부합니다");
            throw new NonMemberException(FAILURE_MESSAGE);
        }
        Object issuedAppId = tokenInfo == null ? null : tokenInfo.get("app_id");
        if (issuedAppId == null || !appId.trim().equals(issuedAppId.toString())) {
            log.warn("우리 앱에 발급되지 않은 카카오 토큰 - app_id: {}", issuedAppId);
            throw new NonMemberException(FAILURE_MESSAGE);
        }
    }
}

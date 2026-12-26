package com.yeogong.demo.security.service;

import com.yeogong.demo.exception.NonMemberException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 카카오 access_token이 우리 앱에 발급된 것인지 비교하는 규칙과, 토큰 정보 조회 응답 처리를 검증한다. */
class KakaoAppTokenVerifierTest {

    private static final String APP_ID = "123456";
    private static final String TOKEN_INFO_URI = "https://kapi.kakao.com/v1/user/access_token_info";

    @Test
    @DisplayName("app_id가 우리 앱과 같으면 통과한다 — 응답은 숫자, 설정값은 문자열(앞뒤 공백 포함 가능)")
    void assertIssuedForOurApp_sameAppId_passes() {
        assertThatCode(() -> new KakaoAppTokenVerifier(" 123456 ").assertIssuedForOurApp(Map.of("app_id", 123456)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("다른 앱에 발급된 토큰이면 거부한다")
    void assertIssuedForOurApp_otherAppId_throws() {
        assertThatThrownBy(() -> new KakaoAppTokenVerifier(APP_ID).assertIssuedForOurApp(Map.of("app_id", 999999)))
                .isInstanceOf(NonMemberException.class);
    }

    @Test
    @DisplayName("응답이 없거나 app_id가 없으면 거부한다")
    void assertIssuedForOurApp_missingAppId_throws() {
        KakaoAppTokenVerifier verifier = new KakaoAppTokenVerifier(APP_ID);

        assertThatThrownBy(() -> verifier.assertIssuedForOurApp(null)).isInstanceOf(NonMemberException.class);
        assertThatThrownBy(() -> verifier.assertIssuedForOurApp(Map.of())).isInstanceOf(NonMemberException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    @DisplayName("앱 ID가 설정되지 않았으면 검증을 건너뛰지 않고 거부한다")
    void assertIssuedForOurApp_appIdNotConfigured_throws(String appId) {
        assertThatThrownBy(() -> new KakaoAppTokenVerifier(appId).assertIssuedForOurApp(Map.of("app_id", 123456)))
                .isInstanceOf(NonMemberException.class);
    }

    @Test
    @DisplayName("verify — 넘겨받은 토큰으로 조회한 app_id가 다르면 거부한다")
    void verify_otherAppToken_throws() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(TOKEN_INFO_URI))
                .andExpect(header("Authorization", "Bearer other-app-token"))
                .andRespond(withSuccess("{\"id\":1,\"app_id\":999999}", MediaType.APPLICATION_JSON));
        RestClient restClient = builder.build();

        try (MockedStatic<RestClient> mocked = mockStatic(RestClient.class)) {
            mocked.when(() -> RestClient.create()).thenReturn(restClient);

            assertThatThrownBy(() -> new KakaoAppTokenVerifier(APP_ID).verify("other-app-token"))
                    .isInstanceOf(NonMemberException.class);
        }
        server.verify();
    }

    @Test
    @DisplayName("verify — 카카오가 오류로 응답하면(만료 토큰 등) NonMemberException")
    void verify_providerError_throwsNonMemberException() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(TOKEN_INFO_URI)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        RestClient restClient = builder.build();

        try (MockedStatic<RestClient> mocked = mockStatic(RestClient.class)) {
            mocked.when(() -> RestClient.create()).thenReturn(restClient);

            assertThatThrownBy(() -> new KakaoAppTokenVerifier(APP_ID).verify("expired-token"))
                    .isInstanceOf(NonMemberException.class);
        }
        server.verify();
    }
}

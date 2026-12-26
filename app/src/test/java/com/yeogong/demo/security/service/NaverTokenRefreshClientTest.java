package com.yeogong.demo.security.service;

import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.security.service.NaverTokenRefreshClient.NaverTokenResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 네이버 refresh_token을 우리 앱 정보로 갱신하는 요청과 응답 해석 규칙을 검증한다. */
class NaverTokenRefreshClientTest {

    private static final String TOKEN_URI = "https://nid.naver.com/oauth2.0/token";

    private final NaverTokenRefreshClient client = new NaverTokenRefreshClient("our-id", "our-secret");

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    @DisplayName("refresh_token이 없으면 외부 호출 없이 IllegalArgumentException")
    void refresh_missingToken_throwsIllegalArgument(String refreshToken) {
        try (MockedStatic<RestClient> mocked = mockStatic(RestClient.class)) {
            assertThatThrownBy(() -> client.refresh(refreshToken))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("providerRefreshToken");
            mocked.verifyNoInteractions();
        }
    }

    @Test
    @DisplayName("우리 앱의 client 정보로 갱신을 요청하고 새 토큰을 돌려준다")
    void refresh_sendsOurClientCredentials() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("client_id", "our-id");
        form.add("client_secret", "our-secret");
        form.add("refresh_token", "sdk-refresh");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(TOKEN_URI))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().formData(form))
                .andRespond(withSuccess("{\"access_token\":\"new-access\"}", MediaType.APPLICATION_JSON));
        RestClient restClient = builder.build();

        try (MockedStatic<RestClient> mocked = mockStatic(RestClient.class)) {
            mocked.when(() -> RestClient.create()).thenReturn(restClient);

            assertThat(client.refresh("sdk-refresh")).isEqualTo(new NaverTokenResponse("new-access", "sdk-refresh"));
        }
        server.verify();
    }

    @Test
    @DisplayName("네이버가 HTTP 오류로 응답하면 NonMemberException")
    void refresh_providerError_throwsNonMemberException() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(TOKEN_URI)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        RestClient restClient = builder.build();

        try (MockedStatic<RestClient> mocked = mockStatic(RestClient.class)) {
            mocked.when(() -> RestClient.create()).thenReturn(restClient);

            assertThatThrownBy(() -> client.refresh("sdk-refresh")).isInstanceOf(NonMemberException.class);
        }
        server.verify();
    }

    @Test
    @DisplayName("200이어도 error만 있거나 access_token이 비어 있으면 거부한다")
    void toTokenResponse_withoutAccessToken_throws() {
        assertThatThrownBy(() -> client.toTokenResponse(null, "old")).isInstanceOf(NonMemberException.class);
        assertThatThrownBy(() -> client.toTokenResponse(Map.of("error", "invalid_request"), "old"))
                .isInstanceOf(NonMemberException.class);
        assertThatThrownBy(() -> client.toTokenResponse(Map.of("access_token", " "), "old"))
                .isInstanceOf(NonMemberException.class);
    }

    @Test
    @DisplayName("새 refresh_token이 오면 그 값을, 비어 있으면 요청에 쓴 값을 돌려준다")
    void toTokenResponse_choosesRefreshToken() {
        assertThat(client.toTokenResponse(Map.of("access_token", "a", "refresh_token", "renewed"), "old").refreshToken())
                .isEqualTo("renewed");
        assertThat(client.toTokenResponse(Map.of("access_token", "a", "refresh_token", ""), "old").refreshToken())
                .isEqualTo("old");
    }
}

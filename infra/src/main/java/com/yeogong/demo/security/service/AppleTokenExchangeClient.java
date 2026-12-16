package com.yeogong.demo.security.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.exception.SocialTokenExchangeException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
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
 * 앱 SDK 방식(task.md 4번) — 네이티브 앱이 Sign in with Apple SDK로 받은 authorizationCode(1회용)를
 * 서버가 애플 토큰 엔드포인트로 교환해 access_token/refresh_token/id_token을 얻는다. client_id/secret은
 * 브라우저 리다이렉트(Services ID, {@link SecurityConfig#appleClientSecretGenerator()})와 달리
 * Bundle ID 기준 {@link SecurityConfig#appleAppClientSecretGenerator()}를 쓴다 — 애플은 code 발급
 * 출처(웹 vs 네이티브 앱)에 따라 client_secret JWT의 sub가 일치하는 client_id로만 교환을 허용한다.
 *
 * <p>authorizationCode는 1회용이고 5분 만료다 — 이 클라이언트는 실패 시 자체 재시도를 하지 않는다
 * (task.md 4-2 — 재시도하면 이미 소비된 코드로 두 번째 호출이 반드시 실패하기 때문. 현재 이 클래스와
 * 호출부인 {@code SocialAuthService} 어디에도 재시도 로직은 없다).</p>
 */
@Slf4j
@Component
public class AppleTokenExchangeClient {

    private static final String TOKEN_URI = "https://appleid.apple.com/auth/token";

    private final AppleClientSecretGenerator appleAppClientSecretGenerator;
    private final ObjectMapper objectMapper;

    // apple.bundle-id — SecurityConfig.appleAppClientSecretGenerator()의 sub와 동일한 값이어야 한다.
    @Value("${apple.bundle-id:}")
    private String bundleId;

    public AppleTokenExchangeClient(
            @Qualifier("appleAppClientSecretGenerator") AppleClientSecretGenerator appleAppClientSecretGenerator,
            ObjectMapper objectMapper) {
        this.appleAppClientSecretGenerator = appleAppClientSecretGenerator;
        this.objectMapper = objectMapper;
    }

    public record AppleTokenResponse(String accessToken, String refreshToken, String idToken) {
    }

    public AppleTokenResponse exchange(String authorizationCode) {
        try {
            Map<String, Object> body = RestClient.create().post()
                    .uri(TOKEN_URI)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(buildForm(authorizationCode))
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> {
                        String providerError = extractProviderError(readErrorBody(res));
                        log.warn("애플 인증 코드 교환 실패 - status: {}, error: {}", res.getStatusCode(), providerError);
                        throw new SocialTokenExchangeException("애플 인증 코드 교환에 실패했습니다",
                                exchangeFailureStatus(res.getStatusCode()), providerError);
                    })
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {
                    });
            if (body == null) {
                throw new SocialTokenExchangeException("애플 인증 코드 교환에 실패했습니다", HttpStatus.BAD_GATEWAY, null);
            }
            return new AppleTokenResponse(
                    (String) body.get("access_token"),
                    (String) body.get("refresh_token"),
                    (String) body.get("id_token"));
        } catch (SocialTokenExchangeException e) {
            throw e;
        } catch (Exception e) {
            log.warn("애플 인증 코드 교환 중 예외 발생 - message: {}", e.getMessage(), e);
            throw new SocialTokenExchangeException("애플 인증 코드 교환에 실패했습니다", HttpStatus.BAD_GATEWAY, null);
        }
    }

    // provider가 4xx로 거부하면 우리 요청 자체가 잘못된 것(코드 만료·재사용 등 — 애플 코드는 1회용
    // 5분 만료라 특히 흔하다)이라 400, 5xx거나 판단할 수 없으면 provider 쪽 문제로 보고 502로
    // 구분한다(task.md 4-2).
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

    private MultiValueMap<String, String> buildForm(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("code", code);
        form.add("client_id", bundleId);
        form.add("client_secret", appleAppClientSecretGenerator.generate());
        form.add("grant_type", "authorization_code");
        return form;
    }
}

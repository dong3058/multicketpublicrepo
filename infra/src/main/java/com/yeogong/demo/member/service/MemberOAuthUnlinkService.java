package com.yeogong.demo.member.service;

import com.yeogong.demo.exception.OAuthUnlinkRetryableException;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.security.service.AppleClientSecretGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

/**
 * 회원 탈퇴 시 OAuth provider unlink. 저장된 {@code providerRefreshToken} 기반으로 시도하되(카카오는
 * 예외 — Admin Key + kakao_id), provider 호출 실패가 탈퇴 자체를 막지는 않는다(회원은 이미 이 호출
 * 이전에 DELETED로 커밋됨). 응답을 두 갈래로만 분류한다 — 재시도 무의미(ALREADY_INVALID
 * 등)는 로그만 남기고, 재시도 가능(RETRYABLE_FAILURE)만 {@link OAuthUnlinkRetryableException}을
 * 던져 기존 DLQ 재시도 인프라(inbox_event FAILED)를 그대로 태운다.
 *
 * <p>호출 지점은 {@code RabbitMqManager.processMemberEvent}(MEMBER_DELETE 분기)다. 한때 탈퇴 회원을
 * 재로그인 시 복구하는 정책 때문에 호출을 꺼뒀으나, 탈퇴 시 member row를 하드 삭제하면서 복구가 없어져
 * 다시 켰다. 저장된 토큰을 읽어야 하므로 member row를 지우는
 * {@code MemberWithdrawalCleanupService#purgeMember}보다 먼저 호출된다.</p>
 */
@Slf4j
@Service
public class MemberOAuthUnlinkService {

    private final MemberAdvanceRepository memberAdvanceRepository;
    private final AppleClientSecretGenerator appleClientSecretGenerator;
    private final AppleClientSecretGenerator appleAppClientSecretGenerator;

    @Value("${kakao.admin-key:}")
    private String kakaoAdminKey;

    @Value("${spring.security.oauth2.client.registration.naver.client-id:}")
    private String naverClientId;

    @Value("${spring.security.oauth2.client.registration.naver.client-secret:}")
    private String naverClientSecret;

    @Value("${apple.service-id:}")
    private String appleServiceId;

    @Value("${apple.bundle-id:}")
    private String appleBundleId;

    public MemberOAuthUnlinkService(
            MemberAdvanceRepository memberAdvanceRepository,
            @Qualifier("appleClientSecretGenerator") AppleClientSecretGenerator appleClientSecretGenerator,
            @Qualifier("appleAppClientSecretGenerator") AppleClientSecretGenerator appleAppClientSecretGenerator) {
        this.memberAdvanceRepository = memberAdvanceRepository;
        this.appleClientSecretGenerator = appleClientSecretGenerator;
        this.appleAppClientSecretGenerator = appleAppClientSecretGenerator;
    }

    // 패키지 접근 — MemberOAuthUnlinkServiceTest가 classify()의 4xx/5xx 분류 로직을 직접 검증할 수 있도록
    // 가시성을 넓혀둔다(SocialLoginMemberService.resolveMember와 동일한 이유).
    enum UnlinkOutcome {
        SUCCESS, ALREADY_INVALID, NO_TOKEN, SKIPPED_LOCAL, RETRYABLE_FAILURE
    }

    public void unlink(Long memberId) {
        Member member = memberAdvanceRepository.findById(memberId).orElse(null);
        if (member == null) {
            log.warn("unlink 대상 회원을 찾을 수 없음 - memberId={}", memberId);
            return;
        }

        LoginType provider = member.getLoginType();
        UnlinkOutcome outcome = switch (provider) {
            case LOCAL -> UnlinkOutcome.SKIPPED_LOCAL;
            case KAKAO -> unlinkKakao(member.getProviderId());
            case GOOGLE -> unlinkGoogle(member.getProviderRefreshToken());
            case NAVER -> unlinkNaver(member.getProviderRefreshToken());
            case APPLE -> unlinkApple(member.getProviderRefreshToken());
        };
        report(provider, memberId, outcome);
    }

    private void report(LoginType provider, Long memberId, UnlinkOutcome outcome) {
        switch (outcome) {
            case SKIPPED_LOCAL -> log.debug("LOCAL 회원 - unlink 대상 아님, memberId={}", memberId);
            case SUCCESS -> log.info("{} unlink 성공 - memberId={}", provider, memberId);
            case NO_TOKEN -> log.warn("{} 저장된 refresh_token/providerId 없음 - unlink 스킵, memberId={}", provider, memberId);
            case ALREADY_INVALID -> log.info("{} 이미 무효화된 연동 - 재시도 불필요, memberId={}", provider, memberId);
            case RETRYABLE_FAILURE -> {
                log.error("{} unlink 일시 실패 - 재시도 큐로 전달, memberId={}", provider, memberId);
                throw new OAuthUnlinkRetryableException(provider + " unlink 실패 - memberId=" + memberId);
            }
        }
    }

    // ── 카카오: Admin Key + kakao_id(providerId) — refresh_token 불필요 ──────────
    private UnlinkOutcome unlinkKakao(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            return UnlinkOutcome.NO_TOKEN;
        }
        if (kakaoAdminKey == null || kakaoAdminKey.isBlank()) {
            log.warn("kakao.admin-key(KAKAO_ADMIN_KEY) 미설정 - unlink 재시도 대상으로 둠");
            return UnlinkOutcome.RETRYABLE_FAILURE;
        }
        return callUnlink(() -> RestClient.create().post()
                .uri("https://kapi.kakao.com/v1/user/unlink")
                .header(HttpHeaders.AUTHORIZATION, "KakaoAK " + kakaoAdminKey)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form("target_id_type", "user_id", "target_id", providerId))
                .retrieve()
                .toBodilessEntity());
    }

    // ── 구글: 저장된 refresh_token으로 revoke ────────────────────────────────
    private UnlinkOutcome unlinkGoogle(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return UnlinkOutcome.NO_TOKEN;
        }
        return callUnlink(() -> RestClient.create().post()
                .uri("https://oauth2.googleapis.com/revoke?token={token}", refreshToken)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .retrieve()
                .toBodilessEntity());
    }

    // ── 네이버: revoke가 access_token만 받으므로 refresh_token → access_token 교환 후 delete ──
    private UnlinkOutcome unlinkNaver(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return UnlinkOutcome.NO_TOKEN;
        }
        try {
            Map<String, Object> tokenResponse = RestClient.create().get()
                    .uri(UriComponentsBuilder.fromHttpUrl("https://nid.naver.com/oauth2.0/token")
                            .queryParam("grant_type", "refresh_token")
                            .queryParam("client_id", naverClientId)
                            .queryParam("client_secret", naverClientSecret)
                            .queryParam("refresh_token", refreshToken)
                            .build().toUri())
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {
                    });
            Object accessToken = tokenResponse == null ? null : tokenResponse.get("access_token");
            if (accessToken == null) {
                // refresh_token 자체가 만료/무효라 access_token 교환에 실패한 경우 — 재시도 무의미.
                return UnlinkOutcome.ALREADY_INVALID;
            }
            return callUnlink(() -> RestClient.create().get()
                    .uri(UriComponentsBuilder.fromHttpUrl("https://nid.naver.com/oauth2.0/token")
                            .queryParam("grant_type", "delete")
                            .queryParam("client_id", naverClientId)
                            .queryParam("client_secret", naverClientSecret)
                            .queryParam("access_token", accessToken)
                            .queryParam("service_provider", "NAVER")
                            .build().toUri())
                    .retrieve()
                    .toBodilessEntity());
        } catch (RestClientResponseException e) {
            return classify(e);
        } catch (Exception e) {
            log.error("네이버 refresh_token 교환 중 오류: {}", e.getMessage());
            return UnlinkOutcome.RETRYABLE_FAILURE;
        }
    }

    // ── 애플: refresh_token 발급 출처(브라우저 Services ID vs 앱 Bundle ID)를 구분해서 저장하지
    // 않으므로, Services ID로 먼저 시도하고 "이미 무효" 응답이면 Bundle ID로 한 번 더 시도한다.
    // (알려진 한계 — docs/PLAN_OAUTH_REFRESH_TOKEN_UNLINK.md 설계 결정 요약 참고)
    private UnlinkOutcome unlinkApple(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return UnlinkOutcome.NO_TOKEN;
        }
        UnlinkOutcome first = revokeApple(refreshToken, appleServiceId, appleClientSecretGenerator);
        if (first != UnlinkOutcome.ALREADY_INVALID) {
            return first;
        }
        return revokeApple(refreshToken, appleBundleId, appleAppClientSecretGenerator);
    }

    private UnlinkOutcome revokeApple(String refreshToken, String clientId, AppleClientSecretGenerator secretGenerator) {
        return callUnlink(() -> RestClient.create().post()
                .uri("https://appleid.apple.com/auth/revoke")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form(
                        "client_id", clientId,
                        "client_secret", secretGenerator.generate(),
                        "token", refreshToken,
                        "token_type_hint", "refresh_token"))
                .retrieve()
                .toBodilessEntity());
    }

    // ── 공통 HTTP 응답 분류 ───────────────────────────────────────────────
    private UnlinkOutcome callUnlink(Runnable call) {
        try {
            call.run();
            return UnlinkOutcome.SUCCESS;
        } catch (RestClientResponseException e) {
            return classify(e);
        } catch (Exception e) {
            log.error("provider unlink 호출 중 오류: {}", e.getMessage());
            return UnlinkOutcome.RETRYABLE_FAILURE;
        }
    }

    // 4xx → 이미 무효/이미 해제됨으로 간주(재시도 무의미), 5xx/그 외 → 재시도 대상.
    UnlinkOutcome classify(RestClientResponseException e) {
        if (e.getStatusCode().is4xxClientError()) {
            return UnlinkOutcome.ALREADY_INVALID;
        }
        return UnlinkOutcome.RETRYABLE_FAILURE;
    }

    private MultiValueMap<String, String> form(String... keyValuePairs) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        for (int i = 0; i < keyValuePairs.length; i += 2) {
            form.add(keyValuePairs[i], keyValuePairs[i + 1]);
        }
        return form;
    }
}

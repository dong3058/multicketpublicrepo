package com.yeogong.demo.member.service;

import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.security.service.AppleClientSecretGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * {@link MemberOAuthUnlinkService}의 HTTP 응답 분류 로직(task.md 2번: ALREADY_INVALID vs
 * RETRYABLE_FAILURE)만 검증한다. 실제 provider 호출(kakao/google/naver/apple RestClient.create())은
 * 이 프로젝트의 기존 관례(SocialAuthServiceTest가 fetch*Attributes를 검증하지 않는 것과 동일)를 따라
 * 제외한다 — 시크릿이 없어 실제 응답을 확인할 수도 없다. classify()는 의존성을 전혀 쓰지 않는 순수
 * 함수라 생성자 인자는 아무 mock이나 넘기면 된다.
 */
class MemberOAuthUnlinkServiceTest {

    private final MemberOAuthUnlinkService service = new MemberOAuthUnlinkService(
            mock(MemberAdvanceRepository.class),
            mock(AppleClientSecretGenerator.class),
            mock(AppleClientSecretGenerator.class));

    @Test
    @DisplayName("4xx 응답은 ALREADY_INVALID로 분류한다 — 재시도 무의미")
    void classify_4xx는_ALREADY_INVALID() {
        HttpClientErrorException e = HttpClientErrorException.create(
                HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY, new byte[0], null);

        assertThat(service.classify(e)).isEqualTo(MemberOAuthUnlinkService.UnlinkOutcome.ALREADY_INVALID);
    }

    @Test
    @DisplayName("5xx 응답은 RETRYABLE_FAILURE로 분류한다 — 재시도 큐 대상")
    void classify_5xx는_RETRYABLE_FAILURE() {
        HttpServerErrorException e = HttpServerErrorException.create(
                HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error", HttpHeaders.EMPTY, new byte[0], null);

        assertThat(service.classify(e)).isEqualTo(MemberOAuthUnlinkService.UnlinkOutcome.RETRYABLE_FAILURE);
    }
}

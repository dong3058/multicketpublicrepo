package com.yeogong.demo.security.service;

import com.yeogong.demo.userlog.domain.DeviceType;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 앱이 보내는 User-Agent는 "Multicket/1.0.0 (iOS)"/"(Android)" 형식의 커스텀 문자열이라, raw
 * 문자열에 "ios"/"android"가 포함되는지만 본다(범용 UA 파서 불필요 — ua_parser 의존성 제거됨).
 * 실제 브라우저(모바일 Safari 등)의 UA는 이 문자열을 포함하지 않으므로 WEB으로 판별된다.
 */
class DeviceTypeResolverTest {

    private final DeviceTypeResolver resolver = new DeviceTypeResolver();

    @ParameterizedTest
    @CsvSource({
            "iOS, IOS",
            "Android, ANDROID",
            "'Multicket/1.0.0 (iOS)', IOS",
            "'Multicket/1.0.0 (Android)', ANDROID",
            "'Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15', WEB",
            "'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36', WEB",
    })
    void resolve_앱_커스텀_UA와_브라우저_UA를_판별한다(String userAgent, DeviceType expected) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("User-Agent")).thenReturn(userAgent);

        DeviceType actual = resolver.resolve(request);

        assertThat(actual).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "iOS, true",
            "Android, true",
            "'Multicket/1.0.0 (iOS)', true",
            "'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36', false",
    })
    void isApp_WEB이_아니면_true를_반환한다(String userAgent, boolean expected) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("User-Agent")).thenReturn(userAgent);

        assertThat(resolver.isApp(request)).isEqualTo(expected);
    }

    @org.junit.jupiter.api.Test
    void User_Agent_헤더가_없으면_WEB으로_판별한다() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("User-Agent")).thenReturn(null);

        assertThat(resolver.resolve(request)).isEqualTo(DeviceType.WEB);
    }
}

package com.yeogong.demo.payment;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("IniRequestId — 이니시스 X-Request-ID 형식(UUID-KST yyyyMMddHHmmssSSS, 54byte)")
class IniRequestIdTest {

    @Test
    @DisplayName("매뉴얼 샘플과 같은 54byte 형식이고, 타임스탬프는 KST 기준이다")
    void format() {
        // 2025-06-05T10:03:51.233Z = KST 19:03:51.233
        Clock clock = Clock.fixed(Instant.parse("2025-06-05T10:03:51.233Z"), ZoneOffset.UTC);

        String id = IniRequestId.generate(clock);

        assertThat(id).hasSize(54)
                .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}-[0-9]{17}")
                .endsWith("-20250605190351233");
    }

    @Test
    @DisplayName("밀리초가 한 자리여도 세 자리로 채워 길이가 54byte로 유지된다")
    void millisPadded() {
        Clock clock = Clock.fixed(Instant.parse("2025-06-05T10:03:51.005Z"), ZoneOffset.UTC);

        assertThat(IniRequestId.generate(clock)).hasSize(54).endsWith("-20250605190351005");
    }

    @Test
    @DisplayName("호출마다 다른 값이다")
    void unique() {
        assertThat(IniRequestId.generate()).isNotEqualTo(IniRequestId.generate());
    }
}

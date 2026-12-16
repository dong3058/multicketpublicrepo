package com.yeogong.demo.payment.service;

import com.yeogong.demo.exception.IniServiceTemporarilyDisabledException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link IniServiceAvailabilityGuard} — KG이니시스 API 임시 비활성화 가드(task.md, "KG이니시스 API
 * 임시 비활성화" 항목). {@link PortOneAvailabilityGuard}와 달리 서킷브레이커 상태와 무관하게 항상 막는
 * 단순 kill switch라 별도 mock 없이 검증한다.
 */
class IniServiceAvailabilityGuardTest {

    private final IniServiceAvailabilityGuard guard = new IniServiceAvailabilityGuard();

    @Test
    @DisplayName("항상 IniServiceTemporarilyDisabledException을 던진다")
    void assertAvailable_alwaysThrows() {
        assertThatThrownBy(guard::assertAvailable)
                .isInstanceOf(IniServiceTemporarilyDisabledException.class);
    }
}

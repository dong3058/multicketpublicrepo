package com.yeogong.demo.settlement;

import com.yeogong.demo.settlement.exception.SettlementValidationException;
import com.yeogong.demo.settlement.support.SettlementFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Settlement — 지급요청 값 계산·판정")
class SettlementTransferStateTest {

    private Settlement settlement(SettlementStatus status, int attempt, String transferId) {
        Settlement s = SettlementFixture.settlement(42L, 10_000L, LocalDate.of(2026, 3, 2));
        ReflectionTestUtils.setField(s, "status", status);
        ReflectionTestUtils.setField(s, "transferAttempt", attempt);
        ReflectionTestUtils.setField(s, "transferId", transferId);
        return s;
    }

    @Test
    @DisplayName("PENDING이면 지급요청할 수 있다")
    void pending_requestable() {
        assertThatCode(() -> settlement(SettlementStatus.PENDING, 0, null).assertTransferRequestable())
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = SettlementStatus.class, names = {"PROCESSING", "REQUESTED"})
    @DisplayName("PENDING이 아니면 지급요청을 거절한다")
    void notPending_rejected(SettlementStatus status) {
        assertThatThrownBy(() -> settlement(status, 0, "settlement-transfer-42").assertTransferRequestable())
                .isInstanceOf(SettlementValidationException.class);
    }

    @Test
    @DisplayName("isProcessing — PROCESSING이고 X-Request-ID가 같을 때만 true(이전 차수·처리 끝난 메시지는 false)")
    void isProcessing() {
        Settlement processing = settlement(SettlementStatus.PROCESSING, 1, "settlement-transfer-42-1");
        assertThat(processing.isProcessing("settlement-transfer-42-1")).isTrue();
        assertThat(processing.isProcessing("settlement-transfer-42")).isFalse();

        assertThat(settlement(SettlementStatus.REQUESTED, 1, "settlement-transfer-42-1")
                .isProcessing("settlement-transfer-42-1")).isFalse();
    }

    @Test
    @DisplayName("초기화 사유는 500자로 자른다")
    void truncateTransferError() {
        assertThat(Settlement.truncateTransferError("a".repeat(600))).hasSize(500);
        assertThat(Settlement.truncateTransferError("짧음")).isEqualTo("짧음");
        assertThat(Settlement.truncateTransferError(null)).isNull();
    }
}

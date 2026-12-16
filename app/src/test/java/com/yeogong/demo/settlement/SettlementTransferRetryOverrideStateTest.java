package com.yeogong.demo.settlement;

import com.yeogong.demo.outbox.InboxEventStatus;
import com.yeogong.demo.settlement.exception.SettlementValidationException;
import com.yeogong.demo.settlement.support.SettlementFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@link Settlement}의 재시도·결과 정정 판정과 {@link SettlementStatus#toInboxStatus} — 실제 엔티티로 본다. */
@DisplayName("Settlement — 지급요청 재시도·결과 정정 판정")
class SettlementTransferRetryOverrideStateTest {

    private Settlement settlement(SettlementStatus status, int attempt) {
        Settlement settlement = SettlementFixture.settlement(42L, 10_000L, LocalDate.of(2026, 2, 27));
        ReflectionTestUtils.setField(settlement, "status", status);
        ReflectionTestUtils.setField(settlement, "transferAttempt", attempt);
        return settlement;
    }

    @Test
    @DisplayName("FAILED는 지급요청(첫 요청 경로)을 거절한다 — 재시도 API를 써야 한다")
    void failed_notRequestable() {
        assertThatThrownBy(() -> settlement(SettlementStatus.FAILED, 0).assertTransferRequestable())
                .isInstanceOf(SettlementValidationException.class)
                .hasMessageContaining("실패한 정산");
    }

    @Test
    @DisplayName("재시도는 FAILED만 허용한다")
    void retryable_onlyFailed() {
        assertThatCode(() -> settlement(SettlementStatus.FAILED, 0).assertTransferRetryable()).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = SettlementStatus.class, names = {"PENDING", "PROCESSING", "REQUESTED"})
    @DisplayName("FAILED가 아니면 재시도를 거절한다")
    void notFailed_notRetryable(SettlementStatus status) {
        assertThatThrownBy(() -> settlement(status, 0).assertTransferRetryable())
                .isInstanceOf(SettlementValidationException.class);
    }

    @Test
    @DisplayName("nextTransferAttempt — 첫 요청(PENDING)은 그대로, 실패 뒤 재시도(FAILED)는 1 늘린다")
    void nextTransferAttempt() {
        assertThat(settlement(SettlementStatus.PENDING, 0).nextTransferAttempt()).isZero();
        assertThat(settlement(SettlementStatus.FAILED, 2).nextTransferAttempt()).isEqualTo(3);
    }

    @ParameterizedTest
    @EnumSource(value = SettlementStatus.class, names = {"PROCESSING", "FAILED"})
    @DisplayName("결과 정정 — PROCESSING·FAILED는 REQUESTED로 정정할 수 있다")
    void overridable_toRequested(SettlementStatus from) {
        assertThatCode(() -> settlement(from, 0).assertResultOverridable(SettlementStatus.REQUESTED))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = SettlementStatus.class, names = {"PROCESSING", "REQUESTED"})
    @DisplayName("결과 정정 — PROCESSING·REQUESTED는 FAILED로 정정할 수 있다")
    void overridable_toFailed(SettlementStatus from) {
        assertThatCode(() -> settlement(from, 0).assertResultOverridable(SettlementStatus.FAILED))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = SettlementStatus.class, names = {"PENDING", "PROCESSING"})
    @DisplayName("결과 정정 — 목표가 REQUESTED·FAILED가 아니면 거절한다")
    void override_invalidTarget(SettlementStatus target) {
        assertThatThrownBy(() -> settlement(SettlementStatus.FAILED, 0).assertResultOverridable(target))
                .isInstanceOf(SettlementValidationException.class);
    }

    @Test
    @DisplayName("결과 정정 — 지급요청 전(PENDING) 정산은 거절한다")
    void override_pending_rejected() {
        assertThatThrownBy(() -> settlement(SettlementStatus.PENDING, 0).assertResultOverridable(SettlementStatus.REQUESTED))
                .isInstanceOf(SettlementValidationException.class);
    }

    @Test
    @DisplayName("결과 정정 — 이미 같은 상태면 거절한다")
    void override_sameStatus_rejected() {
        assertThatThrownBy(() -> settlement(SettlementStatus.REQUESTED, 0).assertResultOverridable(SettlementStatus.REQUESTED))
                .isInstanceOf(SettlementValidationException.class);
    }

    @Test
    @DisplayName("findTransferEventId — 기록된 지급요청 outbox 이벤트 id, 없으면 빈 값")
    void findTransferEventId() {
        Settlement settlement = settlement(SettlementStatus.PROCESSING, 0);
        assertThat(settlement.findTransferEventId()).isEmpty();

        UUID eventId = UUID.randomUUID();
        ReflectionTestUtils.setField(settlement, "transferEventId", eventId);
        assertThat(settlement.findTransferEventId()).contains(eventId);
    }

    @Test
    @DisplayName("toInboxStatus — REQUESTED는 DONE, FAILED는 FAILED, 그 밖은 예외")
    void toInboxStatus() {
        assertThat(SettlementStatus.REQUESTED.toInboxStatus()).isEqualTo(InboxEventStatus.DONE);
        assertThat(SettlementStatus.FAILED.toInboxStatus()).isEqualTo(InboxEventStatus.FAILED);
        assertThatThrownBy(SettlementStatus.PENDING::toInboxStatus).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(SettlementStatus.PROCESSING::toInboxStatus).isInstanceOf(IllegalStateException.class);
    }
}

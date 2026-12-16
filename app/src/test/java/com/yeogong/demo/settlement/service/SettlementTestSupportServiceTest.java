package com.yeogong.demo.settlement.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.settlement.dto.SettlementBulkInsertRow;
import com.yeogong.demo.settlement.exception.SettlementValidationException;
import com.yeogong.demo.settlement.port.SettlementPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementTestSupportService — 연동 테스트용 정산 즉시 생성")
class SettlementTestSupportServiceTest {

    @Mock private PerformancePort performancePort;
    @Mock private SettlementPort settlementPort;
    @InjectMocks private SettlementTestSupportService service;

    @Test
    @DisplayName("창작자의 가장 최근 공연에 오늘자 PENDING 정산 1건을 수수료 없이 요청 금액 그대로 만든다")
    void createsSettlementOnLatestPerformance() {
        when(performancePort.findIdsByMemberId(5L)).thenReturn(List.of(3L, 11L, 7L));
        when(settlementPort.bulkInsert(anyList())).thenReturn(List.of(99L));

        assertThat(service.createSettlementForTest(5L, 1_000L)).isEqualTo(99L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SettlementBulkInsertRow>> captor = ArgumentCaptor.forClass(List.class);
        verify(settlementPort).bulkInsert(captor.capture());
        SettlementBulkInsertRow row = captor.getValue().get(0);
        assertThat(row.performanceId()).isEqualTo(11L);
        assertThat(row.creatorId()).isEqualTo(5L);
        assertThat(row.settlementAmount()).isEqualTo(1_000L);
        assertThat(row.finalAmount()).isEqualTo(1_000L);
        assertThat(row.totalSuccessAmount()).isEqualTo(1_000L);
        assertThat(row.feeRate()).isZero();
        assertThat(row.settlementDate()).isEqualTo(LocalDate.now());
        assertThat(row.enableDate()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L, 100_001L})
    @DisplayName("금액이 1원 미만이거나 100,000원을 넘으면 정산을 만들지 않고 거절한다")
    void amountOutOfRange_rejected(long amount) {
        assertThatThrownBy(() -> service.createSettlementForTest(5L, amount))
                .isInstanceOf(SettlementValidationException.class);
        verifyNoInteractions(performancePort, settlementPort);
    }

    @Test
    @DisplayName("창작자에게 공연이 없으면 거절한다")
    void noPerformance_rejected() {
        when(performancePort.findIdsByMemberId(5L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.createSettlementForTest(5L, 1_000L))
                .isInstanceOf(SettlementValidationException.class)
                .hasMessageContaining("공연이 없어");
        verifyNoInteractions(settlementPort);
    }
}

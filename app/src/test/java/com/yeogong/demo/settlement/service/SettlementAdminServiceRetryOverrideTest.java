package com.yeogong.demo.settlement.service;

import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.SettlementDetailResponse;
import com.yeogong.demo.settlement.dto.SettlementTransferResultUpdateRequest;
import com.yeogong.demo.settlement.exception.SettlementValidationException;
import com.yeogong.demo.settlement.port.SettlementPort;
import com.yeogong.demo.settlement.support.SettlementFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link SettlementAdminService}의 관리자 재시도·결과 정정 — 상태 전이를 위임한 뒤 상세는 읽기 전용 트랜잭션 안에서 만든다
 * (지급요청 경로와 같은 이유: 같은 클래스 메서드를 직접 부르면 @Transactional이 걸리지 않아 지연 로딩이 실패한다).
 * 상태 전이·inbox 동기화 자체는 {@code SettlementTransferRetryOverrideServiceTest}가 본다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementAdminService — 관리자 재시도·결과 정정 후 상세 응답")
class SettlementAdminServiceRetryOverrideTest {

    @Mock private SettlementPort settlementPort;
    @Mock private SettlementTransferService settlementTransferService;
    @Mock private PlatformTransactionManager transactionManager;

    private SettlementAdminService service;

    @BeforeEach
    void setUp() {
        service = new SettlementAdminService(settlementPort, settlementTransferService, transactionManager);
    }

    private void stubDetail(SettlementStatus status) {
        Settlement settlement = SettlementFixture.settlement(42L, 10_000L, LocalDate.of(2026, 12, 1));
        ReflectionTestUtils.setField(settlement, "status", status);
        when(settlementPort.findById(42L)).thenReturn(Optional.of(settlement));
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    @Test
    @DisplayName("retryPgTransfer — 재시도를 위임한 뒤 읽기 전용 트랜잭션 안에서 상세를 읽어 돌려준다")
    void retry_delegatesThenReadsDetailReadOnly() {
        stubDetail(SettlementStatus.PROCESSING);

        SettlementDetailResponse response = service.retryPgTransfer(42L);

        assertThat(response.getId()).isEqualTo(42L);
        assertThat(response.getStatus()).isEqualTo(SettlementStatus.PROCESSING);
        InOrder order = inOrder(settlementTransferService, transactionManager, settlementPort);
        order.verify(settlementTransferService).retryTransfer(42L);
        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        order.verify(transactionManager).getTransaction(definition.capture());
        order.verify(settlementPort).findById(42L);
        order.verify(transactionManager).commit(any());
        assertThat(definition.getValue().isReadOnly()).isTrue();
    }

    @Test
    @DisplayName("retryPgTransfer — 재시도가 거절(400)되면 상세를 읽지 않고 예외를 그대로 전파한다")
    void retry_rejected_noDetailRead() {
        doThrow(new SettlementValidationException("지급요청이 실패한 정산만 재시도할 수 있습니다."))
                .when(settlementTransferService).retryTransfer(42L);

        assertThatThrownBy(() -> service.retryPgTransfer(42L)).isInstanceOf(SettlementValidationException.class);
        verify(settlementPort, never()).findById(anyLong());
        verifyNoInteractions(transactionManager);
    }

    @Test
    @DisplayName("overrideTransferResult — 요청의 목표 상태·사유를 그대로 넘기고, 읽기 전용 트랜잭션 안에서 상세를 읽어 돌려준다")
    void override_delegatesStatusAndReasonThenReadsDetail() {
        stubDetail(SettlementStatus.REQUESTED);

        SettlementDetailResponse response = service.overrideTransferResult(42L,
                new SettlementTransferResultUpdateRequest(SettlementStatus.REQUESTED, "이니시스 지급 확인"));

        assertThat(response.getStatus()).isEqualTo(SettlementStatus.REQUESTED);
        InOrder order = inOrder(settlementTransferService, transactionManager, settlementPort);
        order.verify(settlementTransferService).overrideTransferResult(42L, SettlementStatus.REQUESTED, "이니시스 지급 확인");
        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        order.verify(transactionManager).getTransaction(definition.capture());
        order.verify(settlementPort).findById(42L);
        assertThat(definition.getValue().isReadOnly()).isTrue();
    }

    @Test
    @DisplayName("overrideTransferResult — 정정이 거절(400)되면 상세를 읽지 않는다")
    void override_rejected_noDetailRead() {
        doThrow(new SettlementValidationException("지급요청 전인 정산은 결과를 정정할 수 없습니다."))
                .when(settlementTransferService).overrideTransferResult(42L, SettlementStatus.FAILED, "미지급");

        assertThatThrownBy(() -> service.overrideTransferResult(42L,
                new SettlementTransferResultUpdateRequest(SettlementStatus.FAILED, "미지급")))
                .isInstanceOf(SettlementValidationException.class);
        verify(settlementPort, never()).findById(anyLong());
    }
}

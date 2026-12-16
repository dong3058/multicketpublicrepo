package com.yeogong.demo.settlement.service;

import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.dto.SettlementDetailResponse;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

/**
 * {@link SettlementAdminService#requestPgTransfer} — 지급요청을 접수한 뒤 상세를 읽기 전용 트랜잭션 안에서 만든다.
 * 같은 클래스의 getDetail()을 직접 부르면 @Transactional이 적용되지 않아(open-in-view도 꺼져 있다) 공연 지연 로딩이
 * LazyInitializationException으로 실패했다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementAdminService — 관리자 지급요청 후 상세 응답")
class SettlementAdminServiceTest {

    @Mock private SettlementPort settlementPort;
    @Mock private SettlementTransferService settlementTransferService;
    @Mock private PlatformTransactionManager transactionManager;

    private SettlementAdminService service;

    @BeforeEach
    void setUp() {
        service = new SettlementAdminService(settlementPort, settlementTransferService, transactionManager);
    }

    @Test
    @DisplayName("지급요청을 접수한 뒤, 상세는 읽기 전용 트랜잭션을 열고 그 안에서 조회해 만든다")
    void requestPgTransfer_buildsDetailInsideReadOnlyTransaction() {
        Settlement settlement = SettlementFixture.settlement(42L, 10_000L, LocalDate.of(2026, 12, 1));
        when(settlementPort.findById(42L)).thenReturn(Optional.of(settlement));
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        SettlementDetailResponse response = service.requestPgTransfer(42L);

        assertThat(response.getId()).isEqualTo(42L);
        InOrder order = inOrder(settlementTransferService, transactionManager, settlementPort);
        order.verify(settlementTransferService).requestTransfer(42L);
        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        order.verify(transactionManager).getTransaction(definition.capture());
        order.verify(settlementPort).findById(42L);
        order.verify(transactionManager).commit(any());
        assertThat(definition.getValue().isReadOnly()).isTrue();
    }
}

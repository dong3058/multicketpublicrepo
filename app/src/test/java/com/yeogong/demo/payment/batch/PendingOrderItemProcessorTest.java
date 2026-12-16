package com.yeogong.demo.payment.batch;

import com.yeogong.demo.payment.pending.PendingOrderCancellationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * PendingOrderItemProcessor는 이제 {@link PendingOrderCancellationService}로의 얇은 위임일
 * 뿐이다 — 실제 분기 로직(락 선점, PortOne 예외 매핑 등) 검증은
 * {@code PendingOrderCancellationServiceTest}가 담당한다.
 */
@ExtendWith(MockitoExtension.class)
class PendingOrderItemProcessorTest {

    @Mock private PendingOrderCancellationService pendingOrderCancellationService;

    private PendingOrderItemProcessor processor;

    private static final Long ORDER_ID = 1L;

    @BeforeEach
    void setUp() {
        processor = new PendingOrderItemProcessor(pendingOrderCancellationService);
    }

    @Test
    @DisplayName("서비스가 처리 완료(orderId 반환)하면 그대로 반환한다")
    void delegatesAndReturnsOrderId() {
        when(pendingOrderCancellationService.tryExpirePendingOrder(ORDER_ID))
                .thenReturn(Optional.of(ORDER_ID));

        Long result = processor.process(ORDER_ID);

        assertThat(result).isEqualTo(ORDER_ID);
    }

    @Test
    @DisplayName("서비스가 스킵(빈 Optional)하면 null을 반환한다")
    void delegatesAndReturnsNullOnSkip() {
        when(pendingOrderCancellationService.tryExpirePendingOrder(ORDER_ID))
                .thenReturn(Optional.empty());

        Long result = processor.process(ORDER_ID);

        assertThat(result).isNull();
    }
}

package com.yeogong.demo.settlement.batch;

import com.yeogong.demo.settlement.service.SettlementCreationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.item.Chunk;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementChunkWriter — 회차 정산 생성 위임")
class SettlementChunkWriterTest {

    @Mock private SettlementCreationService settlementCreationService;

    @Test
    @DisplayName("청크의 회차 id 전체를 기준 시각과 함께 한 번에 정산 서비스로 넘긴다")
    void write_delegatesAllRoundsAtOnce() throws Exception {
        LocalDateTime reference = LocalDateTime.of(2026, 10, 17, 0, 0);
        SettlementChunkWriter writer = new SettlementChunkWriter(settlementCreationService, reference);
        when(settlementCreationService.settleRounds(List.of(11L, 12L, 13L), reference)).thenReturn(2);

        writer.write(new Chunk<>(List.of(11L, 12L, 13L)));

        verify(settlementCreationService).settleRounds(List.of(11L, 12L, 13L), reference);
    }
}

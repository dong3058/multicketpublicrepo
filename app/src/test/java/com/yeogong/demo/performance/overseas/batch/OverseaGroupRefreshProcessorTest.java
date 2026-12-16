package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository.IdPair;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OverseaGroupRefreshProcessorTest {

    private static final String KEY = "A:K1|V:V1";
    private static final LocalDate TODAY = LocalDate.of(2031, 3, 10);

    @Mock private OverseaPerformanceRepository performanceRepository;

    private OverseaGroupRefreshProcessor processor() {
        return new OverseaGroupRefreshProcessor(performanceRepository, TODAY);
    }

    private static OverseaPerformance event(long id, Long groupId) {
        OverseaPerformance e = OverseaPerformance.builder().ticketmasterId("TM-" + id).name("Hamilton")
                .attractionId("K1").venueId("V1").build();
        ReflectionTestUtils.setField(e, "id", id);
        e.assignGroup(groupId);
        e.updateDetail(null, null, null, null, null, null, null, null, TODAY.plusDays(id), null, null, null, null);
        return e;
    }

    @Test
    @DisplayName("카드 값을 계산하고, 다른 묶음(또는 미연결)에 있던 회차만 이 묶음으로 옮길 목록에 넣는다")
    void buildsSnapshotAndMoves() {
        when(performanceRepository.findAllByGroupKey(KEY)).thenReturn(List.of(
                event(1, 10L),   // 이미 이 묶음
                event(2, null),  // 신규 회차, 아직 미연결
                event(3, 3L),    // 1회차 묶음 3에서 옮겨옴
                event(4, 3L)));

        OverseaGroupRefreshItem item = processor().process(new OverseaGroupRef(10L, KEY));

        assertThat(item.groupId()).isEqualTo(10L);
        assertThat(item.snapshot().eventCount()).isEqualTo(4);
        assertThat(item.snapshot().ticketmasterId()).isEqualTo("TM-1");
        assertThat(item.assignments()).containsExactly(new IdPair(2L, 10L), new IdPair(3L, 10L), new IdPair(4L, 10L));
        assertThat(item.merges()).containsExactly(new IdPair(3L, 10L));
    }

    @Test
    @DisplayName("회차가 하나도 없는 묶음은 건너뛴다")
    void emptyGroup_skips() {
        when(performanceRepository.findAllByGroupKey("E:TM-9")).thenReturn(List.of());

        assertThat(processor().process(new OverseaGroupRef(9L, "E:TM-9"))).isNull();
    }
}

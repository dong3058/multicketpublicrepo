package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.EventKey;
import com.yeogong.demo.performance.overseas.repository.OverseaGroupBackfillJdbcRepository.KeySource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.repeat.RepeatStatus;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OverseaGroupKeyFillTaskletTest {

    @Mock private OverseaGroupBackfillJdbcRepository repository;

    @Test
    @DisplayName("키 없는 회차를 id 순 페이지로 읽어 묶음 키를 채우고, 다음 페이지는 마지막 id 뒤부터 읽는다")
    void fillsKeysPageByPage() {
        OverseaGroupKeyFillTasklet tasklet = new OverseaGroupKeyFillTasklet(repository);
        when(repository.findEventsWithoutKey(0L, OverseaGroupKeyFillTasklet.PAGE_SIZE)).thenReturn(List.of(
                new KeySource(1L, null, null, "Old Show", "TM-1"),
                new KeySource(5L, "K1", "V1", "Hamilton", "TM-5")));
        when(repository.findEventsWithoutKey(5L, OverseaGroupKeyFillTasklet.PAGE_SIZE)).thenReturn(List.of());

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.CONTINUABLE);
        verify(repository).updateGroupKeys(List.of(new EventKey(1L, "E:TM-1"), new EventKey(5L, "A:K1|V:V1")));

        assertThat(tasklet.execute(null, null)).isEqualTo(RepeatStatus.FINISHED);
    }

    @Test
    @DisplayName("키 없는 회차가 없으면 아무것도 저장하지 않고 끝난다")
    void nothingToFill() {
        when(repository.findEventsWithoutKey(0L, OverseaGroupKeyFillTasklet.PAGE_SIZE)).thenReturn(List.of());

        assertThat(new OverseaGroupKeyFillTasklet(repository).execute(null, null)).isEqualTo(RepeatStatus.FINISHED);
        verify(repository, never()).updateGroupKeys(anyList());
    }
}

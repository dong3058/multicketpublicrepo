package com.yeogong.demo.performance.batch;

import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.item.ItemReader;

import java.time.LocalDateTime;
import java.util.List;

@RequiredArgsConstructor
public class KopisDetailItemReader implements ItemReader<Long> {


    private final List<Long> ids;
    private int index = 0;

    public KopisDetailItemReader(long offset, long limit, LocalDateTime schedulerRunAt,AdvancePerformanceRepository advancePerformanceRepository) {
        long endId = offset + limit - 1;
        this.ids = advancePerformanceRepository.getData(offset,endId,schedulerRunAt);
    }

    @Override
    public Long read() {
        if (index < ids.size()) {
            return ids.get(index++);
        }
        return null;
    }
}

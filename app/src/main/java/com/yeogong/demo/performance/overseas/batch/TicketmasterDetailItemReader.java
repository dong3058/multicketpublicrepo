package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import org.springframework.batch.item.ItemReader;

import java.util.Collections;
import java.util.List;

public class TicketmasterDetailItemReader implements ItemReader<Long> {

    private final List<Long> ids;
    private int index = 0;

    public TicketmasterDetailItemReader(long offset, long limit,
                                         OverseaPerformanceRepository repository) {
        if (limit == 0) {
            this.ids = Collections.emptyList();
        } else {
            long endId = offset + limit - 1;
            this.ids = repository.findIdsByRangeAndDetailNotSynced(offset, endId);
        }
    }

    @Override
    public Long read() {
        if (index < ids.size()) {
            return ids.get(index++);
        }
        return null;
    }
}

package com.yeogong.demo.kopisrest.batch;

import com.yeogong.demo.kopisrest.service.KopisTicketExtractionService;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.item.ItemProcessor;

import java.time.LocalDate;

/** Reader가 넘긴 orderId(Long)를 ticketList 항목으로 스테이징한다({@link KopisTicketExtractionService}). */
@RequiredArgsConstructor
public class KopisTicketExtractItemProcessor implements ItemProcessor<Long, Long> {

    private final KopisTicketExtractionService kopisTicketExtractionService;
    private final LocalDate targetDate;

    @Override
    public Long process(Long orderId) {
        kopisTicketExtractionService.stage(orderId, targetDate);
        return orderId;
    }
}

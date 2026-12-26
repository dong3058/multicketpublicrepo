package com.yeogong.demo.kopisrest.service;

import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.payment.port.OrderPort;
import com.yeogong.demo.kopisrest.port.KopisPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.kopisrest.dto.TicketListItem;
import com.yeogong.demo.kopisrest.entity.KopisOutboundGubun;
import com.yeogong.demo.kopisrest.entity.KopisOutboundItem;
import com.yeogong.demo.kopisrest.mapper.KopisTicketItemMapper;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.service.TicketAccountService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * ticketList 추출 파티션 Worker 전용 — 주문 1건을 티켓 "1매" 단위로 쪼개 여러 개의
 * {@code KopisOutboundItem}(gubun=TICKET_LIST)으로 스테이징한다(운영정책상 {@code ntssNmrsSm}은
 * 항상 1). 4-way 파티션(order_id 범위)으로 병렬 호출되므로 주문 단위로 독립적인
 * {@code @Transactional}이어야 한다({@code PendingOrderCancellationService.tryExpirePendingOrder}와
 * 동일한 사상).
 *
 * <p>예매(1)/취소(2) 둘 다 {@link TicketPurChaseLog#getOriginalCount()}(취소돼도 절대 바뀌지 않는
 * 스냅샷)를 기준으로 같은 방식으로 1매씩 펼친다 — {@code count}(재고 복원용, 취소 시 0으로 리셋)는
 * 쓰지 않는다. 같은 {@code originalCount} 기준으로 같은 순서로 채번하므로, 한 티켓의 예매 행과 취소
 * 행이 항상 같은 {@code ticketInnb}를 갖는다(운영정책 요구사항).</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KopisTicketExtractionService {

    private final OrderPort orderPort;
    private final TicketPurchaseLogPort ticketPurchaseLogPort;
    private final KopisPort kopisPort;
    private final TicketAccountService ticketAccountService;
    private final KopisTicketItemMapper kopisTicketItemMapper;
    private final ObjectMapper objectMapper;

    /**
     * @param orderId    대상 주문 PK
     * @param targetDate 추출 기준일 — {@code order.paidAt}/{@code cancelAt}이 이 날짜에 속하는지로
     *                   예매(1)/취소(2)를 판정한다
     */
    @Transactional
    public void stage(Long orderId, LocalDate targetDate) {
        Order order = orderPort.findById(orderId)
                .orElseThrow(() -> new IllegalStateException("[KopisOutbound] 대상 주문을 찾을 수 없습니다. orderId=" + orderId));

        List<String> eventTypes = resolveEventTypes(order, targetDate);
        if (eventTypes.isEmpty()) {
            // Reader의 WHERE 조건과 모순되는 상황 — 방어적으로만 남겨둔다(정상 흐름에서는 발생하지 않음).
            log.warn("[KopisOutbound] orderId={}는 targetDate={}에 해당하는 예매/취소 이벤트가 없어 건너뜁니다.",
                    orderId, targetDate);
            return;
        }

        Long seatCount = ticketAccountService.findCurrentSeasonAmount(order.getPerformance());
        for (String ntssOrCancl : eventTypes) {
            for (TicketListItem item : buildItems(order, ntssOrCancl, seatCount)) {
                kopisPort.save(
                        KopisOutboundItem.builder()
                                .gubun(KopisOutboundGubun.TICKET_LIST)
                                .targetDate(targetDate)
                                .sortKey(orderId)
                                .ticketInnb(item.getTicketInnb())
                                .eventType(item.getNtssOrCancl())
                                .payload(serialize(item))
                                .build());
            }
        }
    }

    /**
     * 주문의 {@link TicketPurChaseLog}를 {@code originalCount} 기준으로 티켓 1매 단위로 펼쳐 각각
     * 금액을 배분한다. 티켓마다 할인이 다를 수 있으므로 행별 결제액을 그 행의 티켓에 나누고 행의 마지막 티켓이
     * 나머지를 흡수한다. 행별 할인 기록이 없는 과거 주문은 정가(unitPrice) 비례로 내림 계산하고, 마지막 티켓이
     * 반올림 잔액을 흡수한다. 어느 쪽이든 합계가 {@code order.getOriginalPaidAmount()}와 정확히 일치하도록 한다 — 운영정책상
     * 취소결제금액도 예매금액과 동일해야 하므로(예매/취소 공통), 이 합계는 두 이벤트 모두 같은
     * 기준(originalPaidAmount)을 쓴다.
     *
     * <p>이 합계가 같은 날짜의 dailysumList 집계(Order.paidAmount/cancelAmount 기준 별도 계산,
     * {@code KopisOrderQueryRepositoryImpl.getAggregates}) 와 어긋나면 KOPIS 1021 검증에 걸린다.</p>
     */
    private List<TicketListItem> buildItems(Order order, String ntssOrCancl, Long seatCount) {
        // id(PK) 오름차순 고정 — 예매 때와 취소 때 서로 다른 날짜에 각각 호출돼도 항상 같은 순서로
        // 쪼개져야 ticketInnb 채번이 양쪽에서 일치한다(findByOrder_OrderId 주석 참고).
        List<TicketPurChaseLog> logs = ticketPurchaseLogPort.findByOrder_OrderIdOrderByIdAsc(order.getOrderId());
        long totalCount = logs.stream().mapToLong(TicketPurChaseLog::getOriginalCount).sum();
        if (totalCount <= 0) {
            log.warn("[KopisOutbound] orderId={}의 구매 로그 원 수량(originalCount)이 0이라 ticketList 생성을 건너뜁니다.",
                    order.getOrderId());
            return List.of();
        }

        long totalListPrice = logs.stream().mapToLong(l -> l.getUnitPrice() * l.getOriginalCount()).sum();
        long totalActualPaid = order.getOriginalPaidAmount();

        boolean paidByLog = hasPaidAmountPerLog(logs, totalActualPaid);

        List<TicketListItem> items = new ArrayList<>();
        long allocated = 0L;
        long sequence = 0L;
        for (TicketPurChaseLog purchaseLog : logs) {
            for (long i = 0; i < purchaseLog.getOriginalCount(); i++) {
                sequence++;
                long amount;
                if (paidByLog) {
                    long logPaid = purchaseLog.resolvePaidAmount();
                    long perTicket = logPaid / purchaseLog.getOriginalCount();
                    boolean lastOfLog = i == purchaseLog.getOriginalCount() - 1;
                    amount = lastOfLog ? logPaid - perTicket * i : perTicket;
                } else if (sequence == totalCount) {
                    amount = totalActualPaid - allocated; // 마지막 티켓이 반올림 잔액 흡수
                } else if (totalListPrice == 0) {
                    amount = 0L;
                } else {
                    amount = Math.floorDiv(purchaseLog.getUnitPrice() * totalActualPaid, totalListPrice);
                }
                allocated += amount;
                String ticketInnb = order.getOrderId() + "-" + sequence;
                items.add(kopisTicketItemMapper.toTicketListItem(order, purchaseLog, ticketInnb, amount, ntssOrCancl,
                        seatCount));
            }
        }
        return items;
    }

    /** 모든 행의 결제액을 알고 그 합이 주문 결제액과 같을 때만 행별로 나눈다 — 합계가 어긋나면 집계 검증(1021)에 걸린다. */
    private static boolean hasPaidAmountPerLog(List<TicketPurChaseLog> logs, long totalActualPaid) {
        return logs.stream().allMatch(l -> l.getDiscountAmount() != null)
                && logs.stream().mapToLong(TicketPurChaseLog::resolvePaidAmount).sum() == totalActualPaid;
    }

    /**
     * 결제(paidAt)와 취소(cancelAt)를 독립적으로(OR) 판정한다 — 취소는 결제 성공 없이는 존재할 수
     * 없는 상태 전이라(PENDING에서 결제가 안 일어나면 FAIL이지 CANCEL이 아니다, {@code
     * TicketOrderStatus} 참고) 한 주문이 같은 날 "예매도 취소도" 됐을 수 있다. 그 경우 두 이벤트를
     * 모두 보고한다({@code List}에 "1"과 "2"가 둘 다 담김) — 각각 정상적으로 다른 날짜에 걸리면
     * 지금까지처럼 그 날짜의 배치에서만 한 번씩 잡힌다. {@code KopisOrderQueryRepositoryImpl.
     * getAggregates}의 dailysum 집계도 paidAt/cancelAt을 이미 독립 조건으로 보고 있어(둘 다
     * 해당하면 둘 다 집계), 이렇게 해야 ticketList 합계와 dailysum 집계가 항상 일치한다.
     */
    private List<String> resolveEventTypes(Order order, LocalDate targetDate) {
        List<String> eventTypes = new ArrayList<>();
        if (order.isPaidOn(targetDate)) {
            eventTypes.add("1");
        }
        if (order.isCancelledOn(targetDate)) {
            eventTypes.add("2");
        }
        return eventTypes;
    }

    private String serialize(TicketListItem item) {
        try {
            return objectMapper.writeValueAsString(item);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("[KopisOutbound] ticketList 항목 직렬화 실패", e);
        }
    }
}

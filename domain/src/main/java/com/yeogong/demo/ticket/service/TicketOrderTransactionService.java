package com.yeogong.demo.ticket.service;

import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.payment.port.OrderStockPort;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.PaymentIdGenerator;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.OrderMemberSnapshot;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.dto.TicketPurchaseLine;
import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.ticket.dto.TicketPurchaseForm;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.ticket.policy.TicketDiscountPolicy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Order 생성 + TicketDate 잔여 수량 원자적 차감 + TicketPurChaseLog 기록을 SQL 한 문장({@link OrderStockPort})으로 처리한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TicketOrderTransactionService {

    private final OrderStockPort orderStockPort;
    private final TicketPurchaseLogPort ticketPurchaseLogPort;
    private final DiscountPort discountPort;

    /**
     * 결과 — 생성된 Order와 결제 인증 캐싱용 총 금액을 함께 반환한다.
     */
    public record Result(Order order, long totalPrice) {}

    /** 인당 누적 매수에 포함하는 주문 상태 — FAIL/CANCEL 주문의 매수는 세지 않는다(재구매 허용). */
    private static final List<TicketOrderStatus> ACTIVE_ORDER_STATUSES =
            List.of(TicketOrderStatus.PENDING, TicketOrderStatus.SUCCESS);

    /**
     * 회원의 해당 회차 누적 매수가 인당 최대 매수를 넘지 않는지 확인하고, 총액·할인을 계산해 Order와 줄(티켓 종류·할인)별
     * TicketPurChaseLog를 메모리에서 만든 뒤, 재고 차감과 주문·회원 스냅샷·구매 로그 INSERT를 SQL 한 문장
     * ({@link OrderStockPort#insertOrderDeductingStock})으로 쓴다. 재고가 모자라면(잔여 < 요청) 그 문장이 아무것도 쓰지
     * 않고 예외로 끝난다.
     * <p>
     * 트랜잭션을 걸지 않는다 — 재고 UPDATE는 회차 행에 쓰기 잠금을 걸고 커밋까지 쥐는데, 같은 회차를 사는 다른
     * 예매·취소는 회원이 달라도 이 잠금을 기다린다. 쓰기를 한 문장으로 묶어 자동 커밋하면 잠금이 DB 안에서 문장이
     * 도는 동안만 잡힌다(k6 부하 테스트: 쓰기를 여러 문장으로 나눠 트랜잭션 끝에 커밋할 때 회차 하나에 초당 약 8건).
     * 앞의 조회(누적 매수·할인)는 각자 자동 커밋으로 읽는다.
     * <p>
     * 총 차감 수량 = sum(item.count), 총 금액 = sum(price × count) − 줄별 할인 금액 합계.
     * <p>
     * 누적 매수 검사는 "조회 후 판단"이라 같은 회원의 요청이 동시에 들어오면 한도를 넘길 수 있다 — 반드시
     * {@link MemberPurchaseLock}을 잡은 채로 호출해야 한다(쓰기 문장이 자동 커밋된 뒤 락이 풀린다,
     * {@link TicketPurchaseService#purchase} 참고).
     *
     * @param ticketDate  호출부가 검증하며 읽은 회차(분리 상태 — 연관 키와 관람일 스냅샷에만 쓴다)
     * @param performance 그 회차의 공연(같은 이유로 연관 키와 인당 한도 확인에만 쓴다)
     * @param unitPrices  공연의 티켓 타입별 단가
     * @throws TicketException 회차 누적 매수가 인당 최대 매수를 넘거나, 재고 부족 시
     */
    public Result createOrderAndDeduct(Member member, TicketDate ticketDate, Performance performance,
                                       Map<String, Long> unitPrices, TicketPurchaseForm request,
                                       ReservationChannel reservationChannel) {
        List<TicketPurchaseLine> items = request.toPurchaseLines();
        Long ticketDateId = ticketDate.getId();

        long totalCount = items.stream().mapToLong(TicketPurchaseLine::count).sum();

        validateCumulativeLimit(member, ticketDateId, performance, totalCount);

        Map<Long, Discount> discounts = loadApplicableDiscounts(items, request.getPerformanceId(), ticketDate);
        List<TicketDiscountPolicy.TicketLine> lines = items.stream()
                .map(item -> new TicketDiscountPolicy.TicketLine(
                        unitPrice(unitPrices, item), item.count(), discounts.get(item.discountId())))
                .toList();
        List<Long> lineDiscounts = TicketDiscountPolicy.discountAmounts(lines);

        // 할인 금액은 미적용 주문도 0으로 명시 기록해 "할인 없음"과 "이 컬럼이 생기기 전의 과거 주문(null)"을 구분한다.
        long originalPrice = lines.stream().mapToLong(TicketDiscountPolicy.TicketLine::subtotal).sum();
        long discountAmount = lineDiscounts.stream().mapToLong(Long::longValue).sum();
        long totalPrice = originalPrice - discountAmount;

        // 유료 주문은 결제 응답(TicketPurchaseResponse)의 구매자 이름/휴대폰으로 PortOne 결제창을 띄우므로
        // 결제하는 회원 본인의 값이 필수다. 본인인증 없이 직접 입력(PATCH /api/member/me)하는 관객이 아직
        // 입력하지 않은 경우를 여기서 막는다 — 아직 아무것도 저장하지 않은 시점이라 바로 거절된다.
        if (totalPrice > 0 && (isBlank(member.getName()) || isBlank(member.getPhoneNumber()))) {
            throw new TicketException("유료 공연 결제에는 구매자 이름과 휴대폰 번호가 필요합니다. 마이페이지에서 입력해주세요.");
        }

        // 주문은 상태·금액·예매자 정보를 모두 채운 뒤 한 번에 INSERT한다. ticketDate·performance는 분리 상태지만
        // 연관 키로만 쓰여 다시 조회하지 않는다.
        Order order = Order.builder()
                .member(member)
                .performance(performance)
                .ticketDate(ticketDate)
                .ticketOrderStatus(TicketOrderStatus.PENDING)
                .paymentKey(PaymentIdGenerator.generate())
                .build();
        applyBuyerInfo(order, request);
        order.recordReservationChannel(reservationChannel);
        order.applyDiscountSnapshots(discounts.values());
        order.recordPaidAmount(totalPrice);
        order.recordDiscountAmount(discountAmount);

        // ── 무료 주문(총액 0) — 실제 결제가 필요 없으므로 예매 시점에 바로 SUCCESS로 확정한다 ──────────
        // (100% 할인으로 0원이 되는 경우도 동일하게 취급 — 어차피 결제할 금액이 없다.)
        // OrderStatusTransitionService를 거치지 않는다 — 기존 주문에 대한 전이가 아니라 방금 메모리에
        // 생성한(아직 다른 트랜잭션에서 보이지도 않는) Order의 초기 상태를 결정하는 것이라 FSM 범위 밖.
        if (totalPrice == 0) {
            order.confirmSuccess();
            order.updatePaidAt(LocalDateTime.now());
        }
        OrderMemberSnapshot snapshot = OrderMemberSnapshot.of(order, member);
        List<TicketPurChaseLog> purchaseLogs = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            TicketDiscountPolicy.TicketLine line = lines.get(i);
            TicketPurChaseLog purchaseLog = TicketPurChaseLog.builder()
                    .order(order)
                    .unitPrice(line.unitPrice())
                    .ticketType(items.get(i).ticketType())
                    .count(line.count())
                    .build();
            purchaseLog.recordDiscount(line.discount(), lineDiscounts.get(i));
            purchaseLogs.add(purchaseLog);
        }

        Long orderId = orderStockPort.insertOrderDeductingStock(order, snapshot, purchaseLogs, totalCount)
                .orElseThrow(() -> {
                    log.warn("재고 부족으로 구매 실패 - ticketDateId={}, 요청 수량={}", ticketDateId, totalCount);
                    return new TicketException("잔여 티켓이 부족합니다. (요청=" + totalCount + ")");
                });
        order.assignOrderId(orderId);

        log.info("Order 저장 완료 - orderId={}, itemTypes={}, totalCount={}, totalPrice={}, status={}",
                order.getOrderId(), items.size(), totalCount, totalPrice, order.getTicketOrderStatus());
        return new Result(order, totalPrice);
    }

    /**
     * 주문 줄에 쓰인 할인을 한 번에 읽고 이 공연·이 회차 시즌에 쓸 수 있는 할인인지 확인한다. 같은 할인을 여러 줄에 쓸 수
     * 있으므로 중복을 없앤 id로 읽는다.
     */
    private Map<Long, Discount> loadApplicableDiscounts(List<TicketPurchaseLine> items, Long performanceId,
                                                        TicketDate ticketDate) {
        List<Long> discountIds = items.stream()
                .map(TicketPurchaseLine::discountId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, Discount> discounts = new LinkedHashMap<>();
        if (discountIds.isEmpty()) {
            return discounts;
        }
        discountIds.forEach(id -> discounts.put(id, null));
        for (Discount discount : discountPort.findAllById(discountIds)) {
            discount.assertApplicableTo(performanceId);
            discount.assertApplicableToSeason(ticketDate.getSeason());
            discounts.put(discount.getId(), discount);
        }
        if (discounts.containsValue(null)) {
            throw new TicketException("할인 정보를 찾을 수 없습니다.");
        }
        return discounts;
    }

    private long unitPrice(Map<String, Long> unitPrices, TicketPurchaseLine item) {
        Long price = unitPrices.get(item.ticketType());
        if (price == null) {
            throw new TicketException("티켓 가격 정보를 찾을 수 없습니다: " + item.ticketType());
        }
        return price;
    }

    /**
     * 인당 최대 매수({@code maxReservationPerPerson})를 회차 단위 누적으로 적용한다 — 이 회원이 같은 회차에
     * PENDING/SUCCESS 주문으로 이미 예매한 매수(TicketPurChaseLog.count 합계)에 이번 요청 매수를 더해 한도와
     * 비교한다. 한도가 없는(null) 공연은 검사하지 않는다.
     */
    private void validateCumulativeLimit(Member member, Long ticketDateId, Performance performance,
                                         long requestedCount) {
        Integer maxPerPerson = performance.getMaxReservationPerPerson();
        if (maxPerPerson == null) {
            return;
        }
        long reservedCount = ticketPurchaseLogPort.sumCountByMemberAndTicketDateAndStatusIn(
                member.getId(), ticketDateId, ACTIVE_ORDER_STATUSES);
        if (reservedCount + requestedCount > maxPerPerson) {
            throw new TicketException("해당 회차의 인당 최대 예매 수량을 초과하였습니다. (최대 " + maxPerPerson
                    + "매, 기존 예매 " + reservedCount + "매, 요청 " + requestedCount + "매)");
        }
    }

    /**
     * 예매자(실제 관람자) 정보를 요청 값 그대로 Order에 기록한다 — 4개 필드는 요청 DTO의 필수 검증
     * ({@code @Valid})을 통과한 값이라 결제하는 member 정보로 대체하지 않는다.
     */
    private void applyBuyerInfo(Order order, TicketPurchaseForm request) {
        order.recordBuyerInfo(request.getBuyerName(), request.getBuyerBirthDate(),
                request.getBuyerEmail(), request.getBuyerPhoneNumber());
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

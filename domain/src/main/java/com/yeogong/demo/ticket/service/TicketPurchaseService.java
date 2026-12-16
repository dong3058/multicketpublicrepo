package com.yeogong.demo.ticket.service;

import com.yeogong.demo.ticket.port.TicketInfoPort;
import com.yeogong.demo.ticket.port.TicketDatePort;
import com.yeogong.demo.exception.IdentityVerificationRequiredException;
import com.yeogong.demo.exception.PurchaseEligibilityException;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.port.PendingOrderQueue;
import com.yeogong.demo.payment.port.PaymentGatewayAvailability;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.port.TicketOrderCache;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.ticket.dto.TicketPurchaseItem;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequest;
import com.yeogong.demo.ticket.dto.TicketPurchaseResponse;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.ticket.exception.TicketException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class TicketPurchaseService {

    // 이 값 이상인 공연만 본인인증 생년월일로 나이를 확인한다(validateAgeLimit 참고).
    private static final int ADULT_AGE_LIMIT = 19;

    private final TicketDatePort ticketDatePort;
    private final TicketInfoPort ticketInfoPort;
    private final TicketOrderTransactionService ticketOrderTransactionService;
    private final MemberService memberService;
    private final TicketOrderCache ticketOrderCacheService;
    private final PaymentGatewayAvailability portOneAvailabilityGuard;
    private final PendingOrderQueue pendingOrderQueueProducer;
    private final MemberPurchaseLock memberPurchaseLock;

    /**
     * 티켓 예매 — ticketItems 목록 단위로 받아 타입별 TicketPurChaseLog를 생성한다.
     * <p>
     * 회차 단위 동시성 제어는 애플리케이션 락(Redisson)으로 하지 않는다 — 티켓 오픈 시점의
     * 동시 몰림은 {@code RateLimitPolicy.TICKET_PURCHASE}(전체 유저 합산 전역 버킷)가 유입량 자체를
     * 완만하게 흘려보내고, 재고의 정합성(초과판매 방지)은 DB 원자적 쿼리(decreaseAmountLeft, WHERE
     * amountLeft >= qty)의 반환값(0=실패, 1=성공)이 보장한다.
     * <p>
     * 회원 단위로는 {@link MemberPurchaseLock}으로 순차 처리한다 — 회차 누적 매수 검사가 같은 회원의 동시
     * 요청에 뚫리지 않게 하기 위해서다. <b>이 메서드에 {@code @Transactional}을 붙이면 안 된다</b> — 락이
     * {@code createOrderAndDeduct} 트랜잭션 커밋보다 먼저 풀려, 다음 요청이 커밋 전 주문을 못 보고 누적 매수를
     * 적게 센다.
     */
    public TicketPurchaseResponse purchase(TicketPurchaseRequest request, ReservationChannel reservationChannel) {
        portOneAvailabilityGuard.assertAvailable();

        Long ticketDateId = request.getTicketDateId();
        List<TicketPurchaseItem> items = request.getTicketItems();
        validatePurchaseItems(items);

        // 회차와 공연을 한 번에 읽는다. 요청의 공연 id는 회차의 공연과 같아야 하므로 공연을 따로 조회하지 않는다.
        // 공연 삭제·회원 탈퇴로 soft-delete된 회차는 구매할 수 없다.
        TicketDate ticketDate = ticketDatePort.findWithPerformanceById(ticketDateId)
                .filter(td -> !td.isDeleted())
                .orElseThrow(() -> new TicketException("해당 날짜의 공연 티켓이 존재하지 않습니다."));
        validateTicketDateWindow(ticketDate);

        Performance performance = ticketDate.getPerformance();
        if (performance == null || !performance.getId().equals(request.getPerformanceId())) {
            throw new TicketException("선택한 회차가 해당 공연의 회차가 아닙니다.");
        }
        validatePurchasablePerformance(performance, ticketDate);
        validateTicketOpen(performance);
        validateAgeLimit(performance);
        validateReservationDeadline(performance, ticketDate);
        validateMaxPerPerson(performance, items);
        Map<TicketType, Long> unitPrices = validateTicketTypes(ticketDate, items);

        Member member = memberService.securityMemberRead();

        // 여기서 읽은 회차·공연·단가를 그대로 넘겨 트랜잭션 안에서 다시 조회하지 않는다.
        // 람다가 반환되는 시점에 createOrderAndDeduct 트랜잭션은 이미 커밋돼 있다 — 락이 커밋 뒤에 풀린다.
        TicketOrderTransactionService.Result result = memberPurchaseLock.executeWithLock(member.getId(),
                () -> ticketOrderTransactionService.createOrderAndDeduct(
                        member, ticketDate, performance, unitPrices, request, reservationChannel));

        Order order = result.order();

        // 무료 주문(totalPrice=0)은 이미 SUCCESS로 확정되어 있으므로 결제 확인 세션도, PENDING
        // 만료 처리도 필요 없다(만료시킬 PENDING 상태 자체가 없다).
        if (result.totalPrice() == 0) {
            log.info("무료 주문 - 결제 세션 토큰 발급/만료 큐 적재 생략, orderId={}", order.getOrderId());
        } else {
            ticketOrderCacheService.setPurchaseToken(order.getPaymentKey());
            // PENDING 만료 처리(메인 경로) — createOrderAndDeduct()의 트랜잭션이 이미 커밋된
            // 뒤라, 10분 후 컨슈머가 이 orderId를 꺼낼 때는 항상 커밋된 row를 보게 된다.
            pendingOrderQueueProducer.offer(order.getOrderId());
        }

        log.info("티켓 구매 완료 - ticketDateId={}, orderId={}, totalPrice={}, status={}",
                ticketDateId, order.getOrderId(), result.totalPrice(), order.getTicketOrderStatus());

        // 상품명 = 공연명 + 총 매수. 구매자 정보는 order의 예매자(실제 관람자, buyerName 등)가 아니라
        // 결제를 진행한 로그인 회원(member, 토큰 주인) 본인의 데이터를 그대로 노출한다 — 예매자는
        // 대리 예매 시 결제자와 다를 수 있어(TicketPurchaseRequest 참고) 구매자 정보로는 부적합하다.
        long totalCount = items.stream().mapToLong(TicketPurchaseItem::getCount).sum();
        String productName = performance.getTitle() + " " + totalCount + "매";

        return new TicketPurchaseResponse(order.getTicketOrderStatus(), order.getPaymentKey(),
                productName, result.totalPrice(), member.getName(), member.getPhoneNumber(), member.getEmail());
    }

    /**
     * 연령 제한 공연 구매 자격 검사 — 회원 유형과 무관하게 모든 구매자에게 적용된다. JwtAuthFilter의 본인인증
     * 게이트는 창작자 등에만 걸리므로(관객은 면제), 관객이 본인인증 없이 19세 관람 공연을 사는 것은 여기서 막는다.
     *
     * <p>19세 이상 관람 공연({@code ageLimit >= 19})만 생년월일을 확인한다. 그 밖의 연령 제한(만 13세, 15세 등)과
     * null(KOPIS가 연령 정보를 주지 않은 공연)·0(전체관람가)은 회원을 조회하지 않고 통과한다 — 생년월일 확인 없이
     * 구매를 허용하기로 한 기획 결정이다.</p>
     *
     * <p>생년월일은 본인인증으로 저장된 프로필 값만 쓴다(본인인증 이력이 있으면 재인증 없이 그 값으로 판단). 예매
     * 요청의 예매자 생년월일({@code buyerBirthDate})은 공연장 본인확인용 정보일 뿐 여기서 보지 않는다. 판정은 연
     * 나이 기준이다 — 출생연도 &lt;= 올해 - ageLimit이면 통과(2026년 19세 공연이면 2007년생까지).</p>
     * <ul>
     *   <li>본인인증 안 함({@code authCheck != true}) 또는 출생연도 없음 → 회원 유형과 무관하게 428
     *       {@link IdentityVerificationRequiredException} — 관객도 본인인증을 할 수 있게 되어, 앱의 428 처리(본인인증
     *       화면 이동)를 그대로 쓴다</li>
     *   <li>출생연도 &gt; 올해 - ageLimit → 회원 유형과 무관하게 400 {@link PurchaseEligibilityException}
     *       ({@code AGE_RESTRICTED}) — 예전엔 창작자 등만 403이었는데, 403은 JwtAuthFilter가 계정 상태(FROZEN 등)
     *       거부에도 쓰는 코드라 앱이 나이 미달과 구분할 수 없어 사유 코드 하나로 합쳤다</li>
     * </ul>
     */
    private void validateAgeLimit(Performance performance) {
        Integer ageLimit = performance.getAgeLimit();
        if (ageLimit == null || ageLimit < ADULT_AGE_LIMIT) {
            return;
        }

        Member member = memberService.securityMemberRead();
        if (!Boolean.TRUE.equals(member.getAuthCheck())) {
            throw new IdentityVerificationRequiredException("연령 제한 공연은 본인인증 후 예매할 수 있습니다");
        }
        if (member.getYear() == null) {
            throw new IdentityVerificationRequiredException("생년월일 정보가 없습니다. 본인인증을 다시 진행해주세요");
        }

        if (member.getYear() > LocalDate.now().getYear() - ageLimit) {
            String message = "관람 가능한 연령이 아닙니다 (" + ageLimit + "세 이상)";
            throw new PurchaseEligibilityException(PurchaseEligibilityException.AGE_RESTRICTED, message);
        }
    }

    private void validatePurchaseItems(List<TicketPurchaseItem> items) {
        if (items == null || items.isEmpty()) {
            throw new TicketException("구매 항목이 비어 있습니다.");
        }
        for (TicketPurchaseItem item : items) {
            if (item.getCount() == null || item.getCount() <= 0) {
                throw new TicketException("구매 수량은 1 이상이어야 합니다: " + item.getTicketType());
            }
        }
    }

    /**
     * 외부 연동(KOPIS) 공연은 이 서비스에서 예매할 수 없고, 요청의 ticketDateId는 performanceId 공연의
     * 회차여야 한다. 회차와 공연을 따로 조회하므로 이 검사가 없으면 다른 공연의 회차 id를 섞어 보내 주문이
     * 엉뚱한 조합(공연 B + 회차 A)으로 만들어질 수 있다.
     */
    private void validatePurchasablePerformance(Performance performance, TicketDate ticketDate) {
        if (performance.isKopisLinked()) {
            throw new TicketException("KOPIS 연동 공연은 예매할 수 없습니다.");
        }
        Performance dateOwner = ticketDate.getPerformance();
        if (dateOwner == null || !performance.getId().equals(dateOwner.getId())) {
            throw new TicketException("선택한 회차가 해당 공연의 회차가 아닙니다.");
        }
    }

    // 예매 오픈 일시 전에는 예매를 받지 않는다. 공연 수정 guard가 "예매 오픈 전까지만 회차·가격 변경 허용"을
    // 전제로 하므로(PerformanceUpdateService.validateUpdateTiming), 오픈 전 주문이 생기면 그 전제가 깨져 회차
    // 교체 시 주문이 걸린 회차를 지우게 된다. 예매 오픈 일시가 없는 옛 데이터는 제한하지 않는다.
    private void validateTicketOpen(Performance performance) {
        if (!performance.isTicketOpenAt(LocalDateTime.now())) {
            throw new TicketException("아직 예매 오픈 전입니다. 예매 오픈 일시: " + performance.getTicketOpenDate());
        }
    }

    private void validateTicketDateWindow(TicketDate ticketDate) {
        LocalDateTime now = LocalDateTime.now();
        if (!now.isBefore(ticketDate.getEnableDate())) {
            throw new TicketException("이미 지난 공연 날짜입니다. 구매가 불가합니다.");
        }
        // 회차가 속한 시즌의 예매 가능 일자 전에는 팔지 않는다. 시즌 수정(diff)이 "예매 전 시즌에는 주문이 없다"는 전제로
        // 회차를 주문 조회 없이 지우므로, 이 검증이 그 전제를 보장한다.
        LocalDateTime ticketOpenDate = ticketDate.getSeason() == null ? null : ticketDate.getSeason().getTicketOpenDate();
        if (ticketOpenDate != null && now.isBefore(ticketOpenDate)) {
            throw new TicketException("아직 예매가 시작되지 않은 회차입니다. 예매 가능 일자: " + ticketOpenDate);
        }
    }

    private void validateReservationDeadline(Performance performance, TicketDate ticketDate) {
        Integer limitTime = performance.getLimitTime();
        if (limitTime != null &&
                !LocalDateTime.now().isBefore(ticketDate.getEnableDate().minusMinutes(limitTime))) {
            throw new TicketException(
                    "예매 마감 시간이 지났습니다. 공연 시작 " + limitTime + "분 전까지만 예매 가능합니다.");
        }
    }

    /**
     * 요청 1건 자체가 한도를 넘는지만 본다(DB 조회 없이 일찍 거절). 이미 예매한 매수까지 더한 회차 누적 검사는
     * 회원 락 안의 {@code TicketOrderTransactionService.validateCumulativeLimit}이 한다.
     */
    private void validateMaxPerPerson(Performance performance, List<TicketPurchaseItem> items) {
        Integer maxPerPerson = performance.getMaxReservationPerPerson();
        if (maxPerPerson == null) {
            return;
        }
        long totalRequested = items.stream().mapToLong(TicketPurchaseItem::getCount).sum();
        if (totalRequested > maxPerPerson) {
            throw new TicketException(
                    "인당 최대 예매 수량을 초과하였습니다. (최대 " + maxPerPerson + "매, 요청 " + totalRequested + "매)");
        }
    }

    /**
     * 요청한 티켓 타입이 회차가 속한 시즌에 있는지 확인하고(오픈런은 시즌마다 티켓 종류·가격이 다를 수 있다), 타입별 단가를 돌려준다 — 트랜잭션 안에서 단가를 다시 조회하지
     * 않으려고 여기서 한 번 읽은 값을 넘긴다. 같은 타입이 여러 행이면(삭제된 행이 남은 경우) 삭제되지 않은 행의
     * 단가를 쓴다.
     */
    private Map<TicketType, Long> validateTicketTypes(TicketDate ticketDate, List<TicketPurchaseItem> items) {
        if (ticketDate.getSeason() == null) {
            throw new TicketException("해당 공연의 티켓 정보가 존재하지 않습니다.");
        }
        Map<TicketType, TicketInfo> byType = ticketInfoPort.findBySeasonIdAndDeletedFalse(ticketDate.getSeason().getId()).stream()
                .collect(Collectors.toMap(TicketInfo::getTicketType, Function.identity(),
                        (a, b) -> a.isDeleted() ? b : a));
        for (TicketPurchaseItem item : items) {
            if (!byType.containsKey(item.getTicketType())) {
                throw new TicketException("해당 티켓 타입이 존재하지 않습니다: " + item.getTicketType());
            }
        }
        Map<TicketType, Long> unitPrices = new EnumMap<>(TicketType.class);
        byType.forEach((type, info) -> unitPrices.put(type, info.getPrice()));
        return unitPrices;
    }
}

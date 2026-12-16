package com.yeogong.demo.payment.entity;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.policy.RefundPolicy;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.util.crypto.PhoneNumberConverter;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "orders")
@Getter
@NoArgsConstructor
public class Order extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long orderId;

    // 회원 탈퇴 시 member row가 하드 삭제돼도 이 행은 남는다 — FK 없이 member_id 값만 느슨하게 보존한다
    // (089-drop-member-fk-for-withdrawal.sql). 화면 표시는 MemberFallback으로 기본값 처리.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Member member;

    // PaymentIdGenerator가 주문마다 새로 만드는 결제 식별자 — 웹훅이 이 값으로 주문을 찾는다(UNIQUE, changelog 108).
    @Column(unique = true)
    private String paymentKey;

    // 결제 확정 시점(confirm()/webhook Transaction.Paid 둘 다)에 PortOne
    // 응답에서 얻은 결제수단을 한글 라벨(PaymentMethodLabelResolver.describe() 결과, 예: "카드")로
    // 저장해 둔다. 예전에는 관리자 화면(AdminOrderService)만 매 조회 시 PortOne에 실시간 조회해서
    // 보여줬는데, 목록 조회마다 결제건 수만큼 PortOne을 호출하는 건 무료/취소 주문 등 결제수단이
    // 필요 없는 화면에서도 비용이 크다 — 확정 시점에 한 번만 저장해두면 그 이후 조회는 컬럼을
    // 읽기만 하면 된다. 무료 공연처럼 애초에 PortOne 결제가 없는 주문(Order.confirmSuccess()
    // 무인자 버전)은 항상 null.
    private String paymentMethod;

    // ticketDate.performance로도 도달 가능하지만 중복 FK로 별도 저장한다 — 크리에이터 통계 쿼리
    // (OrderAdvanceRepositoryImpl)가 대부분 "이 공연의 주문"부터 필터링하는데, 이 컬럼이 없으면
    // 통계 쿼리마다 Order ⋈ TicketDate ⋈ Performance 3-way 조인이 강제된다. TicketDate.performance는
    // 생성 후 바뀌지 않으므로(회차는 공연이 바뀌지 않음) 두 값이 어긋날 위험은 없다.
    @ManyToOne(fetch = FetchType.LAZY)
    private Performance performance;

    // 주문은 항상 회차에 묶인다(NOT NULL, changelog 107) — 주문이 붙은 회차는 FK 때문에 하드 삭제되지 않고
    // (공연 삭제는 회차를 소프트 삭제), 회차 참조를 비우는 경로도 두지 않는다. KOPIS ticketList와 일별/월별
    // 집계가 같은 주문 집합을 보려면 이 참조가 비지 않아야 한다(KopisOrderQueryRepositoryImpl.getAggregates).
    // 회차 날짜는 아래 enableDate 스냅샷에도 남는다.
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ticket_date_id", nullable = false)
    private TicketDate ticketDate;

    /** ticketDate.enableDate 스냅샷 — 회차 날짜 조회 시 ticket_date 조인을 피하기 위해 구매 시점 값을 복제해 둔다. */
    private LocalDateTime enableDate;

    private Long paidAmount;

    /** 취소로 환불된 금액. 취소 전에는 0, 취소 확정 시 PortOne에 실제로 환불된 금액. 결제대기 취소는 전액, 결제 실패는 0. */
    private Long cancelAmount = 0L;

    @Enumerated(EnumType.STRING)
    @Column(name = "applied_discount_type")
    private DiscountType appliedDiscountType;

    @Column(name = "applied_discount_value")
    private String appliedDiscountValue;

    /**
     * 주문 생성 시점에 적용된 할인의 이름 스냅샷 —
     * {@link com.yeogong.demo.ticket.entity.Discount}는 창작자가 언제든 이름을 바꾸거나
     * 삭제할 수 있는 살아있는 데이터라, 조회 시점에 discount id로 다시 join해 이름을 가져오면 주문
     * 당시와 다른 이름이 보일 수 있다 — 그래서 discount id 자체는 저장하지 않고(스냅샷 원칙,
     * {@link #appliedDiscountType}/{@link #appliedDiscountValue}와 동일) 이름만 문자열로 복제해 둔다.
     */
    @Column(name = "applied_discount_name")
    private String appliedDiscountName;

    /**
     * 주문 생성 시점에 실제로 계산된 할인 금액(정가 - 할인적용 후 금액)을 그대로 저장한 값 — 이 시점에
     * 원가를 알고 있으므로 {@link #estimateDiscountAmount()}처럼 역산할 필요 없이 정확하다. 이 컬럼이
     * 추가되기 전에 생성된 과거 주문은 값이 없어(null) {@link #resolveDiscountAmount()}가 추정치로
     * 대체한다.
     */
    @Column(name = "discount_amount")
    private Long discountAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "ticket_order_status")
    private TicketOrderStatus ticketOrderStatus;

    private LocalDateTime paidAt;
    private LocalDateTime cancelAt;

    /**
     * 창작자가 현장에서 티켓 지급 시 체크하는 수령 여부 — 기본값 false, {@link #markTicketReceived(LocalDateTime)}로만
     * true로 바뀌며 이후 다시 되돌릴 수단은 없다(불가역).
     */
    @Column(name = "ticket_received")
    private Boolean ticketReceived = false;

    /**
     * 예매자(실제 관람자) 이름 — 결제하는 {@link #member} 본인과 다를 수 있다. 요청에 예매자
     * 정보가 없으면
     * {@link com.yeogong.demo.ticket.service.TicketOrderTransactionService}가 member 본인 정보로
     * 채워 {@link #recordBuyerInfo}를 호출하므로, 이 컬럼이 생긴 이후의 주문은 항상 값이 있다. 이
     * 컬럼이 생기기 전(과거)에 만들어진 주문만 값이 없어(null), {@link #resolveBuyerName()}이 member
     * 본인 이름으로 대체한다.
     */
    @Column(name = "buyer_name")
    private String buyerName;

    @Column(name = "buyer_birth_date")
    private LocalDate buyerBirthDate;

    @Column(name = "buyer_email")
    private String buyerEmail;

    /** member.phoneNumber와 동일하게 저장 시 암호화된다. */
    @Convert(converter = PhoneNumberConverter.class)
    @Column(name = "buyer_phone_number")
    private String buyerPhoneNumber;

    /** 예매 경로(웹/모바일) — KOPIS ticketList {@code ntssMthdCode}용. 이 컬럼 추가 전 주문은 null. */
    @Enumerated(EnumType.STRING)
    @Column(name = "reservation_channel")
    private ReservationChannel reservationChannel;

    @Builder
    public Order(Member member, String paymentKey,
                 Performance performance,
                 TicketDate ticketDate,
                 TicketOrderStatus ticketOrderStatus) {
        this.member = member;
        this.paymentKey = paymentKey;
        this.performance = performance;
        this.ticketDate = ticketDate;
        this.enableDate = ticketDate != null ? ticketDate.getEnableDate() : null;
        this.ticketOrderStatus = ticketOrderStatus;
    }

    /**
     * JPA 저장을 거치지 않고 SQL로 INSERT한 주문({@link com.yeogong.demo.payment.port.OrderStockPort#insertOrderDeductingStock})에
     * DB가 발급한 id를 채운다. 이미 id가 있는 주문에는 쓸 수 없다.
     */
    public void assignOrderId(Long orderId) {
        if (this.orderId != null) {
            throw new IllegalStateException("이미 id가 있는 주문입니다: " + this.orderId);
        }
        this.orderId = orderId;
    }

    public void confirmSuccess() {
        this.ticketOrderStatus = TicketOrderStatus.SUCCESS;
    }

    /**
     * 관리자/시스템 레벨 취소 — 결제가 실제로 완결되지 않은 주문(PENDING → FAIL)에 적용된다
     * (예: confirm 금액 불일치 후 PortOne 관리자 취소, 15분 초과 PENDING 배치 정리, 세션 만료 후 웹훅 정리).
     * PortOne이 결제 실패(Transaction.Failed)를 알려온 경우 전용 — "결제를 시도했다가 성사되지 않았다"는 기록일 뿐
     * 확정된 결제가 없으므로, 결제 금액·취소(환불) 금액을 모두 0으로 고정한다 — 결제·환불 집계(정산, 통계, CSV)에 어떤 금액도 남기지 않기 위함이다.
     * 원래 결제 예정이던 매수는 {@code TicketPurChaseLog.originalCount}에 남는다.
     */
    public void failPayment() {
        this.ticketOrderStatus = TicketOrderStatus.FAIL;
        this.cancelAmount = 0L;
        this.paidAmount = 0L;
    }

    /**
     * 결제대기(PENDING) 주문을 서버·관리자가 취소해 FAIL로 확정한다 — 만료 정리(지연 큐·배치), 관리자 PENDING 취소,
     * PortOne 취소 웹훅(PENDING 분기), confirm 금액 불일치 후 관리자 전액 취소가 여기에 해당한다.
     * 결제 실패({@link #failPayment()})와 달리 결제 예정 금액을 일수 비율과 무관하게 무조건 전액 환불로 기록한다
     * ({@code cancelAmount = paidAmount}, {@code paidAmount = 0}).
     */
    public void failPaymentWithFullRefund() {
        this.ticketOrderStatus = TicketOrderStatus.FAIL;
        this.cancelAmount = this.paidAmount;
        this.paidAmount = 0L;
    }

    /**
     * PortOne 검증 없이(예: 무료 주문) 정책에 따라 스스로 환불액을 계산해 취소를 확정한다.
     * PortOne이 실제로 처리한 취소 금액을 알고 있는 경로는 {@link #cancelOrder(LocalDateTime, long)}를 쓴다.
     *
     * <p>실제 호출부가 현재 코드 전체에 없다 — 죽은 코드지만 제거는 이번 범위 밖이다.</p>
     */
    public void cancelOrder() {
        LocalDateTime now = LocalDateTime.now();
        applyCancellation(now, calculateRefundAmount(now));
    }

    /**
     * PortOne이 실제로 확정한 취소 시각·금액을 그대로 반영해 취소를 확정한다(웹훅 검증 경로 전용).
     * 정책상 기대 환불액과 다르더라도 이미 실제로 이체가 끝난 PortOne 측 금액을 우선한다 — 불일치 여부는
     * 호출자({@code PaymentTransactionService#webhookConfirmCancel})가 먼저 검증·로깅한다.
     */
    public void cancelOrder(LocalDateTime cancelledAt, long actualRefundAmount) {
        applyCancellation(cancelledAt, actualRefundAmount);
    }

    private void applyCancellation(LocalDateTime cancelledAt, long refundAmount) {
        this.ticketOrderStatus = TicketOrderStatus.CANCEL;
        this.cancelAt = cancelledAt;
        this.cancelAmount = refundAmount;
        this.paidAmount -= refundAmount;
    }

    /**
     * 고객이 직접 취소를 요청하는 시점(asOf) 기준 환불 금액을 계산한다 — 관람일(enableDate)까지 남은
     * 일수에 따라 {@link #refundRatePercent(LocalDateTime)}의 환불 비율을 적용한다. 단, 예매 후
     * 유예시간 이내 취소이면서 관람일 최소 일수 이상 전까지에 해당하면 비율과 무관하게 전액 환불한다
     * ({@link #isEarlyCancelWithinGracePeriod(LocalDateTime)}, 구체적인 값은 {@link RefundPolicy} 참고).
     *
     * <p>{@link #cancelOrder()}가 실제 취소를 확정하기 전, {@code cancelAt}이 아직 null인 시점에도
     * (예: 취소 요청 검증 단계) {@code LocalDateTime.now()}를 넘겨 같은 기준으로 예상 환불액을
     * 미리 계산할 수 있도록 시각을 파라미터로 받는다.</p>
     */
    public long calculateRefundAmount(LocalDateTime asOf) {
        if (isEarlyCancelWithinGracePeriod(asOf)) {
            return this.paidAmount;
        }
        return this.paidAmount * refundRatePercent(asOf) / 100;
    }

    /** 예매 후 유예시간 이내 + 관람일 최소 일수 이상 전까지의 취소 — 두 조건을 모두 만족하면 전액 환불
     *  예외가 적용된다. 구체적인 시간/일수 값은 {@link RefundPolicy#GRACE_PERIOD_HOURS}/
     *  {@link RefundPolicy#GRACE_PERIOD_MIN_DAYS_BEFORE_PERFORMANCE} 참고. */
    private boolean isEarlyCancelWithinGracePeriod(LocalDateTime asOf) {
        if (this.enableDate == null) {
            return false;
        }
        boolean withinGracePeriodOfPurchase =
                !asOf.isAfter(this.getCreateDate().plusHours(RefundPolicy.GRACE_PERIOD_HOURS));
        long daysUntilPerformance = ChronoUnit.DAYS.between(asOf.toLocalDate(), this.enableDate.toLocalDate());
        return withinGracePeriodOfPurchase && daysUntilPerformance >= RefundPolicy.GRACE_PERIOD_MIN_DAYS_BEFORE_PERFORMANCE;
    }

    /**
     * 관람일까지 남은 일수에 따른 환불 비율(%) — 실제 구간 표는 {@link RefundPolicy} 참고
     * (GET /notice/refund-policy 응답과 취소/환불 규정 공지 문구가 이 표를 그대로 공유한다).
     */
    private long refundRatePercent(LocalDateTime asOf) {
        if (this.enableDate == null) {
            return 100L; // ticketDate 스냅샷이 없는 예외 상황 — 정책 계산 불가하므로 보수적으로 전액 환불 처리
        }
        if (!asOf.isBefore(this.enableDate)) {
            return RefundPolicy.AFTER_PERFORMANCE_STARTED_PERCENT;
        }
        long daysUntilPerformance = ChronoUnit.DAYS.between(asOf.toLocalDate(), this.enableDate.toLocalDate());
        return RefundPolicy.resolvePercent(daysUntilPerformance);
    }

    public void updatePaidAt(LocalDateTime time) {
        this.paidAt = time;
    }

    /**
     * 결제 확정 경로(confirm()/webhook Transaction.Paid)가 PortOne 응답에서
     * 얻은 결제수단 라벨을 기록한다. 조회 실패 등으로 라벨을 못 구했으면 {@code null}을 그대로
     * 넘겨도 무방하다(결제수단은 부가 정보라 이 실패가 결제 확정 자체를 막지 않는다).
     */
    public void updatePaymentMethod(String paymentMethod) {
        this.paymentMethod = paymentMethod;
    }

    /**
     * 취소 여부와 무관하게 "구매 확정 시점에 실제로 결제된(할인 적용 후) 총액"을 반환한다.
     * {@link #applyCancellation}가 취소분을 paidAmount에서 cancelAmount로 옮기기만 할 뿐 둘의 합은
     * 항상 보존되므로, 이미 취소된 주문이라도 이 합으로 원래 결제 확정 금액을 그대로 복원할 수 있다.
     */
    public long getOriginalPaidAmount() {
        return this.paidAmount + this.cancelAmount;
    }

    /**
     * 할인 종류({@link #appliedDiscountType}/{@link #appliedDiscountValue})를 바탕으로 원가 대비
     * 할인액을 역산한다(관리자 주문 상세 조회 전용).
     *
     * <p>{@code TicketPurChaseLog}는 취소 시 재고 복원 처리를 위해 count가 0으로 초기화되므로
     * ({@link com.yeogong.demo.payment.service.PaymentTransactionService#confirmCancel}
     * 참고), 취소된 주문은 구매 로그를 다시 합산해 원가를 구할 수 없다 — 대신 주문 생성 시점에
     * 이미 할인 적용 후 값으로 저장된 {@link #getOriginalPaidAmount()}를 기준으로 역산한다.
     * 정확한 원가 재현이 아니라 추정치임에 유의한다.</p>
     */
    public long estimateDiscountAmount() {
        if (appliedDiscountType == null || appliedDiscountValue == null) {
            return 0L;
        }
        long originalPaidAmount = getOriginalPaidAmount();
        long value = Long.parseLong(appliedDiscountValue);
        return switch (appliedDiscountType) {
            case FIXED -> value;
            case PERCENT -> {
                if (value >= 100) {
                    // 100% 할인은 결제확정금액도 0이라 원가를 역산할 기준값 자체가 없다 — 추정 불가.
                    yield 0L;
                }
                long estimatedOriginalAmount = Math.round(originalPaidAmount * 100.0 / (100 - value));
                yield estimatedOriginalAmount - originalPaidAmount;
            }
        };
    }

    public void applyDiscountSnapshot(DiscountType discountType, String discountValue, String discountName) {
        this.appliedDiscountType = discountType;
        this.appliedDiscountValue = discountValue;
        this.appliedDiscountName = discountName;
    }

    public void recordPaidAmount(Long amount) {
        this.paidAmount = amount;
    }

    /**
     * 주문 생성 시점에 실제로 계산된 할인 금액을 기록한다({@link com.yeogong.demo.ticket.service.TicketOrderTransactionService}
     * 전용) — 할인이 없는 주문도 0을 명시적으로 기록해, "값이 없어 모르는 것(과거 주문)"과 "할인이 0원인 것"을
     * null 여부로 구분할 수 있게 한다.
     */
    public void recordDiscountAmount(Long discountAmount) {
        this.discountAmount = discountAmount;
    }

    /**
     * 화면에 표시할 할인 금액 — 이 컬럼이 채워진(null이 아닌) 주문은 그 정확한 값을 그대로 쓰고, 컬럼
     * 도입 이전에 생성돼 값이 없는 과거 주문만 {@link #estimateDiscountAmount()} 추정치로 대체한다.
     */
    public long resolveDiscountAmount() {
        return discountAmount != null ? discountAmount : estimateDiscountAmount();
    }

    /**
     * 예매자(실제 관람자) 정보를 기록한다({@link com.yeogong.demo.ticket.service.TicketOrderTransactionService}
     * 전용) — 결제하는 {@link #member} 본인과 구분되는 값이다. 요청에 예매자 정보가 없을 때 member
     * 본인 정보로 채울지는 호출자가 이미 판단해 값을 정해 넘긴다(이 메서드는 그 값을 그대로 기록만 한다).
     */
    public void recordBuyerInfo(String buyerName, LocalDate buyerBirthDate, String buyerEmail, String buyerPhoneNumber) {
        this.buyerName = buyerName;
        this.buyerBirthDate = buyerBirthDate;
        this.buyerEmail = buyerEmail;
        this.buyerPhoneNumber = buyerPhoneNumber;
    }

    public void recordReservationChannel(ReservationChannel reservationChannel) {
        this.reservationChannel = reservationChannel;
    }

    /**
     * 화면/관리자 조회용 예매자 이름 — {@link #resolveDiscountAmount()}와 동일한 과거-데이터 보정
     * 패턴이다. buyer_name 컬럼이 생기기 전(과거)에 만들어진 주문만 값이 없어(null), 결제한 member
     * 본인 이름으로 대체한다.
     */
    public String resolveBuyerName() {
        return buyerName != null ? buyerName : member.getName();
    }

    public LocalDate resolveBuyerBirthDate() {
        return buyerBirthDate != null ? buyerBirthDate : member.getBirthDate();
    }

    public String resolveBuyerEmail() {
        return buyerEmail != null ? buyerEmail : member.getEmail();
    }

    public String resolveBuyerPhoneNumber() {
        return buyerPhoneNumber != null ? buyerPhoneNumber : member.getPhoneNumber();
    }

    /**
     * 현장 티켓 지급 시 창작자가 수령 여부를 체크하는 처리 — 기본값 false에서 한 번만 true로 바뀌며,
     * 이 메서드 외에는 값을 바꿀 수단이 없으므로 true가 된 이후에는 조작이 불가능하다.
     *
     * <p>방어로직 두 가지: (1) 결제가 완료(SUCCESS)된 주문만 수령 처리할 수 있다 — PENDING/FAIL/CANCEL 주문은
     * 대상이 아니다, (2) 실제 관람일(enableDate) 당일에만 처리할 수 있다 — 공연 전후로 잘못 체크되는 것을
     * 막기 위함이다.</p>
     */
    /** 결제가 아직 확정되지 않은(PENDING) 주문은 "취소"가 아니라 실패/만료로 정리돼야 하므로 취소 대상이 아니다. */
    public void assertPaymentConfirmed() {
        if (this.ticketOrderStatus == TicketOrderStatus.PENDING) {
            throw new TicketException(
                    "결제 확인이 완료된 주문만 취소할 수 있습니다. 현재 상태: " + this.ticketOrderStatus);
        }
    }

    /**
     * 취소 가능 시점 판정 — 현장에서 이미 티켓을 수령 처리했거나({@link #markTicketReceived}, 불가역) 공연이 이미
     * 시작된 주문은 취소할 수 없다. enableDate가 없는(ticketDate 스냅샷이 없는) 예외 상황은 판단 근거가 없으므로
     * 보수적으로 막지 않는다 — 환불액 계산의 "정책 계산 불가 시 100% 환불" 기본값과 같은 취지.
     */
    public void assertCancellableAt(LocalDateTime now) {
        if (Boolean.TRUE.equals(this.ticketReceived)) {
            throw new TicketException("이미 티켓을 수령 처리한 주문은 취소할 수 없습니다.");
        }
        if (this.enableDate != null && !now.isBefore(this.enableDate)) {
            throw new TicketException("공연이 이미 시작되어 취소할 수 없습니다.");
        }
        if (this.enableDate != null && !now.toLocalDate().isBefore(this.enableDate.toLocalDate())) {
            throw new TicketException("관람일 당일에는 취소할 수 없습니다.");
        }
    }

    /** KOPIS 일별 전송용 — 그 날짜에 결제(예매)됐는지. 같은 날 예매와 취소가 모두 일어났을 수 있어 {@link #isCancelledOn}과 독립이다. */
    public boolean isPaidOn(LocalDate date) {
        return this.paidAt != null && this.paidAt.toLocalDate().equals(date);
    }

    /** KOPIS 일별 전송용 — 그 날짜에 취소됐는지. */
    public boolean isCancelledOn(LocalDate date) {
        return this.cancelAt != null && this.cancelAt.toLocalDate().equals(date);
    }

    public void markTicketReceived(LocalDateTime now) {
        if (Boolean.TRUE.equals(this.ticketReceived)) {
            throw new TicketException("이미 티켓 수령 처리가 완료되어 변경할 수 없습니다.");
        }
        if (this.ticketOrderStatus != TicketOrderStatus.SUCCESS) {
            throw new TicketException("결제완료(SUCCESS) 상태인 주문만 티켓 수령 처리를 할 수 있습니다.");
        }
        if (this.enableDate == null || !this.enableDate.toLocalDate().isEqual(now.toLocalDate())) {
            throw new TicketException("실제 공연 날짜에만 티켓 수령 처리를 할 수 있습니다.");
        }
        this.ticketReceived = true;
    }
}

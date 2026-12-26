package com.yeogong.demo.payment.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.policy.AppliedDiscountNames;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Getter
@NoArgsConstructor
public class OrderListDto {

    @Schema(description = "주문 id값. 결제 확인/취소/현금영수증 조회 등 주문을 식별해야 하는 API에는 이 값이 아니라 " +
            "paymentId를 사용해야 한다 — 이 값은 다음 페이지 조회 시 cursorId로 넘기는 페이지네이션 커서 용도로만 쓴다.", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long orderId;
    @Schema(description = "결제 ID (PortOne paymentId). 결제 확인/취소/현금영수증 조회 등 이 주문을 다시 참조할 때 쓰는 식별자.",
            example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c", requiredMode = Schema.RequiredMode.REQUIRED)
    private String paymentId;
    @Schema(description = "예매일자")
    private LocalDateTime enableDate;
    @Schema(description = "구매일자")
    private LocalDateTime purchaseDate;
    @Schema(description = "티켓 예매상태 — PENDING(결제대기)/SUCCESS(결제완료)/FAIL(결제실패)/CANCEL(결제취소). 목록 조회에는 SUCCESS·CANCEL만 나오고, " +
            "PENDING·FAIL은 paymentId 단건 조회에서만 볼 수 있다", example = "CANCEL")
    private TicketOrderStatus ticketOrderStatus;
    @Schema(description = "구매한 티켓 정보 — 티켓 종류와 적용 할인이 같은 티켓끼리 한 항목")
    private List<TicketInfoDtos> ticketInfoDtosList;
    @Schema(description = "실제 결제 확정액(할인 반영) — 주문에 저장된 결제 금액 그대로(paidAmount + cancelAmount). 취소 주문도 원래 결제했던 금액, " +
            "결제대기 취소로 FAIL이 된 주문은 결제 예정 금액(전액 환불 처리), 결제 실패(Transaction.Failed)로 FAIL이 된 주문은 0")
    private Long finalPaymentAmount;
    @Schema(description = "최종 환불 금액 — 결제사에 실제로 환불 요청해 주문에 저장된 금액(cancelAmount) 그대로. 조회 시점에 환불 " +
            "비율로 다시 계산하지 않는다. CANCEL은 관람일까지 남은 일수별 환불 비율(또는 관리자 지정 금액)로 환불된 금액, " +
            "결제대기 취소로 FAIL이 된 주문은 결제 예정 금액 전액, 결제 실패·SUCCESS·PENDING은 0", example = "9000")
    private Long refundAmount;
    @Schema(description = "할인명 — 조회 시점에 티켓별 구매 로그의 할인 스냅샷에서 조립한다(이름이 바뀌거나 삭제될 수 있는 " +
            "discount id 자체는 내려주지 않는다). 할인 미적용 주문은 null. 종류·값·이름이 같은 할인은 한 번만, " +
            "서로 다른 할인은 \", \"로 이어 붙인다(티켓별 할인은 ticketInfoDtosList 참고)")
    private String discountName;
    @Schema(description = "할인 금액 — 주문 생성 시점에 실제 계산돼 저장된 값. 이 필드가 생기기 전(과거)에 " +
            "생성된 주문은 값이 없어 0으로 내려간다")
    private Long discountAmount;
    @Schema(description = "공연 id")
    private Long performanceId;
    @Schema(description = "공연 제목")
    private String performanceTitle;
    @Schema(description = "공연 포스터 URL")
    private String posterUrl;
    @Schema(description = "공연 장소")
    private String venueName;

    @Schema(description = "예매자 이름 — 결제한 회원 본인과 다를 수 있다. 예매 시 예매자 정보를 " +
            "별도로 입력하지 않은 주문은 결제한 회원 본인 이름이 대신 채워진다")
    private String buyerName;

    @Schema(description = "예매자 생년월일")
    private LocalDate buyerBirthDate;

    @Schema(description = "예매자 이메일")
    private String buyerEmail;

    @Schema(description = "예매자 전화번호")
    private String buyerPhoneNumber;

    @JsonIgnore
    private DiscountType discountType;
    @JsonIgnore
    private String discountValue;

    @Schema(description = "주문 회차가 속한 시즌 ID. 시즌이 없는 주문이면 null")
    private Long seasonId;

    @Schema(description = "주문 회차가 속한 시즌 번호(1부터, 표기용). 시즌이 없는 주문이면 null", example = "2")
    private Integer seasonNo;

    public OrderListDto(Long orderId, String paymentId, LocalDateTime enableDate, LocalDateTime purchaseDate,
                        TicketOrderStatus ticketOrderStatus,
                        DiscountType discountType, String discountValue, Long discountAmount,
                        Long finalPaymentAmount, Long refundAmount,
                        Long performanceId, String performanceTitle, String posterUrl, String venueName,
                        String buyerName, LocalDate buyerBirthDate, String buyerEmail, String buyerPhoneNumber) {
        this.orderId = orderId;
        this.paymentId = paymentId;
        this.enableDate = enableDate;
        this.purchaseDate = purchaseDate;
        this.ticketOrderStatus = ticketOrderStatus;
        this.discountType = discountType;
        this.discountValue = discountValue;
        this.discountAmount = discountAmount;
        this.finalPaymentAmount = finalPaymentAmount;
        this.refundAmount = refundAmount;
        this.performanceId = performanceId;
        this.performanceTitle = performanceTitle;
        this.posterUrl = posterUrl;
        this.venueName = venueName;
        this.buyerName = buyerName;
        this.buyerBirthDate = buyerBirthDate;
        this.buyerEmail = buyerEmail;
        this.buyerPhoneNumber = buyerPhoneNumber;
    }

    // 시즌(seasonId/seasonNo)까지 받는 프로젝션용 생성자 — 기존 생성자를 쓰는 곳(테스트 등)은 그대로 둔다.
    public OrderListDto(Long orderId, String paymentId, LocalDateTime enableDate, LocalDateTime purchaseDate,
                        TicketOrderStatus ticketOrderStatus,
                        DiscountType discountType, String discountValue, Long discountAmount,
                        Long finalPaymentAmount, Long refundAmount,
                        Long performanceId, String performanceTitle, String posterUrl, String venueName,
                        String buyerName, LocalDate buyerBirthDate, String buyerEmail, String buyerPhoneNumber,
                        Long seasonId, Integer seasonNo) {
        this(orderId, paymentId, enableDate, purchaseDate, ticketOrderStatus, discountType, discountValue,
                discountAmount, finalPaymentAmount, refundAmount, performanceId, performanceTitle, posterUrl, venueName,
                buyerName, buyerBirthDate, buyerEmail, buyerPhoneNumber);
        this.seasonId = seasonId;
        this.seasonNo = seasonNo;
    }

    public void addTicketInfo(TicketInfoDtos ticketInfoDto) {
        if (ticketInfoDtosList == null) ticketInfoDtosList = new ArrayList<>();
        ticketInfoDtosList.add(ticketInfoDto);
        discountName = AppliedDiscountNames.join(ticketInfoDtosList.stream()
                .map(ti -> new AppliedDiscountNames.AppliedDiscount(
                        ti.getDiscountType(), ti.getDiscountValue(), ti.getDiscountName())));
    }

}

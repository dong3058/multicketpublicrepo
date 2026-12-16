package com.yeogong.demo.creator.dto;

import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;

/**
 * 창작자 전용 예매자 리스트 화면 한 행 — 회차 단건 간략 리스트(누가 예매했는지)와
 * 공연 전체 예매+취소 내역 화면 양쪽에서 공통으로 쓴다.
 */
@Getter
public class CreatorReservationRowDto {

    @Schema(description = "주문 ID — 티켓 수령 처리 API 호출 시 이 값을 사용한다")
    private final Long orderId;

    // task.md 1번 — 창작자 전체 예매자 통합 목록(공연 여러 개를 한 번에 훑는 화면)에서 각 행이
    // 어느 공연 소속인지 구분해야 해서 추가됐다. 기존 공연 단위 화면(performanceId가 이미 경로에
    // 있는 화면)에서도 그대로 채워지지만 굳이 쓰이지 않을 뿐이다.
    @Schema(description = "공연 ID")
    private final Long performanceId;

    @Schema(description = "공연명")
    private final String performanceTitle;

    @Schema(description = "공연장명")
    private final String venueName;

    @Schema(description = "공연 일자/시간 (회차)")
    private final LocalDateTime enableDate;

    @Schema(description = "예매자명 — 예매 시 입력한 예매자명(buyerName). 예매자명 기록 이전의 과거 주문은 null", nullable = true)
    private final String reserverName;

    @Schema(description = "예매자 연락처 (마스킹) — 예매 시 입력한 예매자 연락처(buyerPhoneNumber). 값이 없는 과거 주문은 \"****\"", example = "***-****-5678")
    private final String reserverPhone;

    @Schema(description = "매수 — 해당 주문의 티켓 수량 합계(예매 시점 원래 수량, 취소 주문도 원래 매수)")
    private final Long ticketCount;

    @Schema(description = "티켓 유형 — 현재 '일반'으로 고정")
    private final TicketType ticketType = TicketType.NORMAL;

    @Schema(description = "할인 유형 — 할인 미적용이면 null")
    private final DiscountType discountType;

    @Schema(description = "할인 값 — 할인 미적용이면 null")
    private final String discountValue;

    @Schema(description = "할인 금액 — 주문 생성 시점에 실제 계산돼 저장된 값. 이 필드가 생기기 전(과거)에 " +
            "생성된 주문은 값이 없어 0으로 내려간다")
    private final Long discountAmount;

    @Schema(description = "예매 상태 (SUCCESS/CANCEL 등)")
    private final TicketOrderStatus ticketOrderStatus;

    @Schema(description = "티켓 수령 여부 체크박스 — 현장 지급 시 창작자가 체크. true가 되면 되돌릴 수 없다. " +
            "결제완료(ticketOrderStatus=SUCCESS) 주문만 수령 처리할 수 있다(취소 주문은 체크 비활성화 대상, 서버도 거부)")
    private final Boolean ticketReceived;

    @Schema(description = "주문 회차가 속한 시즌 ID. 시즌이 없는 주문이면 null")
    private Long seasonId;

    @Schema(description = "주문 회차가 속한 시즌 번호(1부터, 표기용). 시즌이 없는 주문이면 null", example = "2")
    private Integer seasonNo;

    public CreatorReservationRowDto(Long orderId, Long performanceId, String performanceTitle, String venueName,
                                    LocalDateTime enableDate, String reserverName, String reserverPhone,
                                    Long ticketCount, DiscountType discountType, String discountValue,
                                    Long discountAmount,
                                    TicketOrderStatus ticketOrderStatus, Boolean ticketReceived) {
        this.orderId = orderId;
        this.performanceId = performanceId;
        this.performanceTitle = performanceTitle;
        this.venueName = venueName;
        this.enableDate = enableDate;
        this.reserverName = reserverName;
        this.reserverPhone = maskPhone(reserverPhone);
        this.ticketCount = ticketCount;
        this.discountType = discountType;
        this.discountValue = discountValue;
        this.discountAmount = discountAmount != null ? discountAmount : 0L;
        this.ticketOrderStatus = ticketOrderStatus;
        this.ticketReceived = ticketReceived;
    }

    // 시즌(seasonId/seasonNo)까지 받는 프로젝션용 생성자 — 기존 생성자를 쓰는 곳(테스트 등)은 그대로 둔다.
    public CreatorReservationRowDto(Long orderId, Long performanceId, String performanceTitle, String venueName,
                                    LocalDateTime enableDate, String reserverName, String reserverPhone,
                                    Long ticketCount, DiscountType discountType, String discountValue,
                                    Long discountAmount,
                                    TicketOrderStatus ticketOrderStatus, Boolean ticketReceived,
                                    Long seasonId, Integer seasonNo) {
        this(orderId, performanceId, performanceTitle, venueName, enableDate, reserverName, reserverPhone, ticketCount, discountType, discountValue, discountAmount, ticketOrderStatus, ticketReceived);
        this.seasonId = seasonId;
        this.seasonNo = seasonNo;
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return "****";
        String digits = phone.replaceAll("\\D", "");
        if (digits.length() < 4) return "****";
        return "***-****-" + digits.substring(digits.length() - 4);
    }
}

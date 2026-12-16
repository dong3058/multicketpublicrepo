package com.yeogong.demo.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
@Schema(description = "관리자 — 회원 구매/주문 내역 목록 항목")
public class AdminOrderListDto {

    @Schema(description = "주문 ID. 다음 페이지 조회 시 cursorId로 그대로 전달한다.", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long orderId;

    @Schema(description = "예매번호 (PortOne paymentId). 상세 조회·취소·환불 등 이 주문을 다시 참조할 때 쓰는 식별자.",
            example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c", requiredMode = Schema.RequiredMode.REQUIRED)
    private String paymentId;

    @Schema(description = "예매일 (결제 확정 시각). 아직 결제가 확정되지 않은 주문(PENDING 등)은 null.")
    private LocalDateTime paidAt;

    @Schema(description = "결제 수단 — Order에 저장된 값을 그대로 내려준다(결제 확정 시점에 기록됨). " +
            "이 컬럼이 생기기 전(과거) 주문은 PortOne에 실시간 조회한 결과로 대신 채워진다 — 둘 다 " +
            "PortOne에 결제 기록이 없으면 null.",
            example = "카드")
    private String paymentMethod;

    @Schema(description = "예매자 이름 — 결제한 회원 본인과 다를 수 있다(예매 시 예매자 정보를 별도로 " +
            "입력하지 않은 주문은 결제한 회원 본인 이름이 대신 채워진다)", example = "홍길동")
    private String buyerName;

    @Schema(description = "예매자 이메일", example = "hong@example.com")
    private String buyerEmail;

    @Schema(description = "예매자 전화번호 (마스킹 없이 그대로 제공)", example = "010-1234-5678")
    private String buyerPhoneNumber;

    public AdminOrderListDto(Long orderId, String paymentId, LocalDateTime paidAt, String paymentMethod,
                             String buyerName, String buyerEmail, String buyerPhoneNumber) {
        this.orderId = orderId;
        this.paymentId = paymentId;
        this.paidAt = paidAt;
        this.paymentMethod = paymentMethod;
        this.buyerName = buyerName;
        this.buyerEmail = buyerEmail;
        this.buyerPhoneNumber = buyerPhoneNumber;
    }

    /**
     * DB 프로젝션의 paymentMethod가 null(이 컬럼이 생기기 전 과거 주문)일 때만
     * {@code AdminOrderService}가 PortOne 실시간 조회 결과로 보충한다.
     */
    public void assignPaymentMethod(String paymentMethod) {
        this.paymentMethod = paymentMethod;
    }
}

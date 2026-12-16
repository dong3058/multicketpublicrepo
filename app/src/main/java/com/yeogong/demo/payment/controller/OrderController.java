package com.yeogong.demo.payment.controller;

import com.yeogong.demo.payment.dto.CancelAmountPreviewResponse;
import com.yeogong.demo.payment.dto.CashReceiptUrlResponse;
import com.yeogong.demo.payment.dto.OrderListDto;
import com.yeogong.demo.payment.dto.OrderListFilter;
import com.yeogong.demo.payment.dto.PaymentCancelRequest;
import com.yeogong.demo.payment.dto.PaymentCancelResponse;
import com.yeogong.demo.payment.dto.PaymentConfirmRequest;
import com.yeogong.demo.payment.dto.PaymentConfirmResponse;
import com.yeogong.demo.payment.dto.ResponseOrderDto;
import com.yeogong.demo.payment.service.PaymentService;
import com.yeogong.demo.ticket.service.TicketAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;


@Tag(name = "Order", description = "주문·결제 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/order")
public class OrderController {

    private final PaymentService paymentService;
    private final TicketAccountService ticketAccountService;

    @Operation(summary = "결제 확인",
            description = "PortOne으로부터 받은 paymentToken과 티켓 구매 응답의 paymentId·금액을 전달하면 " +
                    "서버에서 PortOne에 재검증 후 주문 상태를 SUCCESS 또는 FAIL로 확정합니다.")
    @ApiResponse(responseCode = "200", description = "결제 확인 처리 완료",
            content = @Content(schema = @Schema(implementation = PaymentConfirmResponse.class)))
    @PostMapping("/ticket/confirm")
    public ResponseEntity<PaymentConfirmResponse> confirmTicketPayment(
            @RequestBody PaymentConfirmRequest request) {
        return ResponseEntity.ok(paymentService.confirm(request));
    }

    @Operation(summary = "취소 예상 금액 조회",
            description = "지금 이 주문을 취소하면 얼마가 환불되는지 미리 계산해 반환합니다. 소비자가 직접 취소를 " +
                    "진행할 때는(POST /order/ticket/cancel) 이 API를 먼저 호출해야 합니다 — 조회 결과는 서버 " +
                    "Redis에 조회한 회원 정보와 함께 캐싱되고, 이어지는 취소 요청은 요청 본문의 amount가 아니라 " +
                    "이 캐시된 금액으로 처리되며 그 요청을 보낸 회원이 이 조회를 한 회원과 같은지도 함께 " +
                    "검증됩니다. 캐시는 응답의 validForMinutes(분)가 지나면 만료되며, 만료 후 취소를 시도하면 " +
                    "다시 이 API부터 호출해야 합니다. SUCCESS 상태이면서 아직 티켓을 수령 처리하지 않았고 " +
                    "공연 시작 전인 본인 주문만 조회할 수 있습니다 — 티켓을 이미 수령했거나 공연이 시작된 " +
                    "주문은 예외가 발생합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CancelAmountPreviewResponse.class)))
    @GetMapping("/ticket/{paymentId}/cancel-amount")
    public ResponseEntity<CancelAmountPreviewResponse> previewCancelAmount(
            @Parameter(description = "결제 ID (PortOne paymentId)", required = true,
                    example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c")
            @PathVariable(name = "paymentId", required = true) String paymentId) {
        return ResponseEntity.ok(paymentService.previewCancelAmount(paymentId));
    }

    @Operation(summary = "결제 취소",
            description = "SUCCESS 상태인 주문을 취소합니다. 이 API를 호출하기 전에 반드시 " +
                    "GET /order/ticket/{paymentId}/cancel-amount를 먼저 호출해야 합니다 — 환불 금액은 " +
                    "그 조회 시점에 서버가 계산·캐싱해둔 값(관람일까지 남은 일수 기준 환불 정책)이 그대로 " +
                    "적용되므로, 이 요청 바디에는 금액(amount·currentCancelableAmount) 필드 자체가 없습니다. 캐시가 없으면(조회를 " +
                    "안 했거나 TTL 만료) 예외가 발생하고, 캐시를 조회한 회원과 지금 취소를 요청한 회원이 " +
                    "다르면(로그인 계정이 바뀐 경우 등)도 예외가 발생합니다. 조회 시점 이후 티켓이 수령 " +
                    "처리됐거나 공연이 시작됐다면 취소 자체가 차단됩니다. 처리 후 주문 상태는 항상 CANCEL로 확정됩니다. " +
                    "이미 CANCEL 상태인 주문을 다시 요청하면 예외가 발생합니다. PENDING(아직 결제 미확정) " +
                    "주문은 이 API로 취소할 수 없습니다 — 결제 확인이 완료된(SUCCESS) 주문만 취소 대상이며, " +
                    "PENDING 주문 정리는 서버가 자동으로 처리합니다(사용자가 직접 취소를 요청할 방법은 없고, " +
                    "결제를 다시 시도하지 않으면 서버가 일정 시간 뒤 정리합니다).")
    @ApiResponse(responseCode = "200", description = "결제 취소 처리 완료",
            content = @Content(schema = @Schema(implementation = PaymentCancelResponse.class)))
    @PostMapping("/ticket/cancel")
    public ResponseEntity<PaymentCancelResponse> cancelTicketPayment(
            @RequestBody PaymentCancelRequest request) {
        return ResponseEntity.ok(paymentService.cancelPayment(request));
    }

    @Operation(summary = "order 리스트 조회",
            description = "회원의 주문 리스트를 조회 기준(filter)에 따라 조회합니다. " +
                    "SUCCESS(결제완료, 공연 시작 전후 구분 없음), CANCEL(취소 + 결제 실패 — 응답의 ticketOrderStatus로 CANCEL/FAIL 구분), " +
                    "PENDING(아직 결제 확정 전인 주문) 중 하나를 선택합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "ok",
            content = @Content(schema = @Schema(implementation = ResponseOrderDto.class)))
    @GetMapping("/orders/{cursorId}")
    public ResponseEntity<ResponseOrderDto> getOrderList(
            @Parameter(description = "커서 id값 최초에는 0값", required = true, example = "1")
            @PathVariable(name = "cursorId", required = true) Long cursorId,
            @Parameter(description = "조회 기준", required = true, example = "SUCCESS")
            @RequestParam(name = "filter", required = true) OrderListFilter filter) {
        return ResponseEntity.ok(ticketAccountService.getOrderList(cursorId, filter));
    }

    @Operation(summary = "주문 단건 조회",
            description = "paymentId(PortOne paymentId)로 본인 주문 한 건을 조회합니다. " +
                    "본인 소유가 아니거나 존재하지 않는 paymentId면 예외가 발생합니다.")
    @ApiResponse(responseCode = "200", description = "ok",
            content = @Content(schema = @Schema(implementation = OrderListDto.class)))
    @GetMapping("/ticket/{paymentId}")
    public ResponseEntity<OrderListDto> getOrder(
            @Parameter(description = "결제 ID (PortOne paymentId)", required = true,
                    example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c")
            @PathVariable(name = "paymentId", required = true) String paymentId) {
        return ResponseEntity.ok(ticketAccountService.getOrderByPaymentId(paymentId));
    }

    @Operation(summary = "현금영수증 조회 URL 조회",
            description = "본인 주문에 발급된 현금영수증의 조회 URL을 반환합니다. " +
                    "발급된 현금영수증이 없으면 예외가 발생합니다.")
    @ApiResponse(responseCode = "200", description = "ok",
            content = @Content(schema = @Schema(implementation = CashReceiptUrlResponse.class)))
    @GetMapping("/ticket/{paymentId}/cash-receipt")
    public ResponseEntity<CashReceiptUrlResponse> getCashReceiptUrl(
            @Parameter(description = "결제 ID (PortOne paymentId)", required = true,
                    example = "3f2c1e8a9b7d4a6e8f1c2d5e6f7a8b9c")
            @PathVariable(name = "paymentId", required = true) String paymentId) {
        return ResponseEntity.ok(paymentService.getCashReceiptUrl(paymentId));
    }
}

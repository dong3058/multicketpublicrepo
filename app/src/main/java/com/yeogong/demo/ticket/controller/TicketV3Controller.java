package com.yeogong.demo.ticket.controller;

import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequestV3;
import com.yeogong.demo.ticket.dto.TicketPurchaseResponse;
import com.yeogong.demo.ticket.service.TicketPurchaseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * v3 전용 티켓 구매 — 할인을 주문 단위({@code discountId})가 아니라 구매 항목 단위로 받는 것만 v1과 다르다.
 * v1({@link TicketController})은 기존 계약을 유지한다. {@link com.yeogong.demo.config.web.ApiVersionPathConfig}의
 * 전역 {@code /api/v1} 대상에서 빠지므로 전체 경로를 직접 적는다.
 */
@Tag(name = "Ticket V3", description = "티켓 구매 API (v3 — 티켓마다 할인 선택)")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v3/ticket")
public class TicketV3Controller {

    private final TicketPurchaseService ticketPurchaseService;
    private final DeviceTypeResolver deviceTypeResolver;

    @Operation(summary = "티켓 구매 (v3, 티켓별 할인)",
            description = "v1(`POST /api/v1/ticket/purchase`)과 같은 구매 흐름이되, 할인을 주문 전체에 하나가 아니라 " +
                    "`ticketItems[].discountId`로 항목마다 받습니다.\n\n" +
                    "**할인 규칙**\n" +
                    "- 티켓 한 장에는 할인 하나만 적용됩니다. 할인별로 매수를 나눠 담으세요" +
                    "(예: 3장에 서로 다른 할인 3개 → `count: 1`인 항목 3개, 할인 없는 티켓은 `discountId: null`).\n" +
                    "- 할인은 티켓 종류와 무관하게 쓸 수 있고, 같은 할인을 여러 장에 써도 됩니다.\n" +
                    "- PERCENT는 같은 할인을 쓴 티켓 금액 합계에서 원 단위 미만을 버리고, FIXED는 장당 할인 금액만큼 빼되 티켓 가격을 넘지 않습니다.\n" +
                    "- 결제 금액(purchaseAmount)은 할인 적용 후 금액의 합계입니다.\n\n" +
                    "취소는 v1과 같이 주문 단위 전체 취소만 됩니다. 응답의 paymentId를 결제 확인 API" +
                    "(`POST /api/v1/order/ticket/confirm`)에 전달하세요. 예매자 정보, 결제자 이름·휴대폰 번호, 19세 관람 공연, " +
                    "예매 경로 판별 규칙은 v1과 같습니다.")
    @ApiResponse(responseCode = "200", description = "구매 주문 생성 성공",
            content = @Content(schema = @Schema(implementation = TicketPurchaseResponse.class)))
    @ApiResponse(responseCode = "400", description = "없거나 삭제된 할인, 다른 공연·시즌의 할인, 없는 티켓 종류, 19세 공연 연령 미달" +
            "(data=AGE_RESTRICTED), 요청 값 검증 실패, 재고 부족 등 구매 불가, 또는 유료 주문인데 결제자 이름/휴대폰 번호가 없는 경우")
    @ApiResponse(responseCode = "428", description = "19세 관람 공연인데 본인인증을 안 했거나 생년월일이 없음. " +
            "data=IDENTITY_VERIFICATION_REQUIRED")
    @PostMapping("/purchase")
    public ResponseEntity<TicketPurchaseResponse> purchase(
            @RequestBody @Valid TicketPurchaseRequestV3 request, HttpServletRequest httpRequest) {
        ReservationChannel reservationChannel = ReservationChannel.from(deviceTypeResolver.resolve(httpRequest));
        return ResponseEntity.ok(ticketPurchaseService.purchase(request, reservationChannel));
    }
}

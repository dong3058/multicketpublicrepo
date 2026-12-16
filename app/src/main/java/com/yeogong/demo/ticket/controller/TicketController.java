package com.yeogong.demo.ticket.controller;

import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequest;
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

@Tag(name = "Ticket", description = "티켓 구매 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/ticket")
public class TicketController {

    private final TicketPurchaseService ticketPurchaseService;
    private final DeviceTypeResolver deviceTypeResolver;

    @Operation(summary = "티켓 구매",
            description = "재고를 차감하고 주문을 생성합니다. " +
                    "응답의 paymentId를 결제 확인 API(/order/ticket/confirm)에 전달하세요. " +
                    "예매자 정보(buyerName/buyerBirthDate/buyerEmail/buyerPhoneNumber)는 전부 필수이며 주문에 그대로 기록됩니다. " +
                    "유료 주문(할인 적용 후 금액 > 0)은 결제하는 회원의 이름·휴대폰 번호가 필요하며 없으면 400입니다 " +
                    "(PATCH /api/member/me로 먼저 입력). 무료 주문은 필요 없습니다.\n\n" +
                    "**19세 관람 공연(ageLimit >= 19)** — 회원 유형과 무관하게 본인인증 생년월일이 있어야 하고, 연 나이 기준" +
                    "(출생연도 <= 올해 - ageLimit)을 넘어야 합니다. 본인인증이 없으면 관객·창작자 모두 428 " +
                    "(data=IDENTITY_VERIFICATION_REQUIRED), 연령 미달이면 회원 유형과 무관하게 400(data=AGE_RESTRICTED)입니다. " +
                    "그 밖의 연령 제한(만 13세, 15세 등)은 생년월일 확인 없이 구매할 수 있습니다.\n\n" +
                    "예매 경로(웹/모바일)는 User-Agent로 서버가 판별해 주문에 기록합니다 " +
                    "(앱은 \"Multicket/{버전} (iOS|Android)\" 형식 User-Agent 필요).")
    @ApiResponse(responseCode = "200", description = "구매 주문 생성 성공",
            content = @Content(schema = @Schema(implementation = TicketPurchaseResponse.class)))
    @ApiResponse(responseCode = "400", description = "19세 공연 연령 미달(data=AGE_RESTRICTED, 관객·창작자 공통), 예매자 정보 누락 등 요청 값 검증 실패, KOPIS 연동 공연이거나 회차(ticketDateId)가 해당 공연의 회차가 아님, 재고 부족·중복 예매 등 구매 불가, 또는 유료 주문인데 " +
            "결제자 이름/휴대폰 번호가 없는 경우(재고 차감·주문 저장은 롤백됨)")
    @ApiResponse(responseCode = "428", description = "19세 관람 공연인데 본인인증을 안 했거나 생년월일이 없음(관객·창작자 공통). " +
            "data=IDENTITY_VERIFICATION_REQUIRED")
    @PostMapping("/purchase")
    public ResponseEntity<TicketPurchaseResponse> purchase(
            @RequestBody @Valid TicketPurchaseRequest request, HttpServletRequest httpRequest) {
        // 예매 경로(KOPIS ntssMthdCode용)는 클라이언트 자기신고가 아니라 User-Agent로 서버가 판별한다
        // (FcmController 등과 동일한 DeviceTypeResolver 사용).
        ReservationChannel reservationChannel = ReservationChannel.from(deviceTypeResolver.resolve(httpRequest));
        return ResponseEntity.ok(ticketPurchaseService.purchase(request, reservationChannel));
    }
}

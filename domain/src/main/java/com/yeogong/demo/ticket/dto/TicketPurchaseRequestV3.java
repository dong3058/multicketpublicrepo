package com.yeogong.demo.ticket.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yeogong.demo.userlog.UserLogContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

/** v3 티켓 구매 요청 — v1({@link TicketPurchaseRequest})의 주문 단위 {@code discountId}가 항목별 할인으로 옮겨졌다. */
@Getter
@NoArgsConstructor
@Schema(description = "티켓 구매 요청 (v3 — 항목별 할인)")
public class TicketPurchaseRequestV3 implements UserLogContext, TicketPurchaseForm {

    @NotNull
    @Schema(description = "선택한 회차(ticket date) ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long ticketDateId;

    @NotNull
    @Schema(description = "공연 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long performanceId;

    @NotEmpty
    @Schema(description = "구매 항목 목록. 할인별로 매수를 나눠 담는다(예: 3장에 서로 다른 할인 3개면 count=1인 항목 3개)",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<@NotNull @Valid TicketPurchaseItemV3> ticketItems;

    @NotBlank
    @Schema(description = "예매자 이름 (필수)", example = "홍길동", requiredMode = Schema.RequiredMode.REQUIRED)
    private String buyerName;

    @NotNull
    @Schema(description = "예매자 생년월일 (필수)", example = "1990-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDate buyerBirthDate;

    @NotBlank
    @Email(regexp = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", message = "이메일 형식이 올바르지 않습니다")
    @Schema(description = "예매자 이메일 (필수, 이메일 형식)", example = "hong@example.com", requiredMode = Schema.RequiredMode.REQUIRED)
    private String buyerEmail;

    @NotBlank
    @Pattern(regexp = "^01[016789]\\d{7,8}$", message = "휴대폰 번호는 하이픈 없이 숫자만 입력해주세요")
    @Schema(description = "예매자 전화번호 (필수, 하이픈 없는 숫자 10~11자리)", example = "01012345678", requiredMode = Schema.RequiredMode.REQUIRED)
    private String buyerPhoneNumber;

    @JsonIgnore
    @Override
    public Long getRefId() {
        return performanceId;
    }

    @Override
    public List<TicketPurchaseLine> toPurchaseLines() {
        return ticketItems.stream()
                .map(item -> new TicketPurchaseLine(item.getTicketType(), item.getCount(), item.getDiscountId()))
                .toList();
    }
}

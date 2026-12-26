package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.userlog.UserLogContext;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

@Getter
@NoArgsConstructor
public class TicketPurchaseRequest implements UserLogContext, TicketPurchaseForm {

    /** 락 키 및 Redis Hash 키 */
    @NotNull
    @Schema(description = "선택한 공연날짜(ticket date)의 id값")
    private Long ticketDateId;
    /** 캐시 미스 시 TicketAccount 조회용 */
    @NotNull
    @Schema(description = "공연의id값")
    private Long performanceId;
    /** 티켓 타입별 구매 수량 목록 */
    @Schema(description = "티켓 타입별 구매 수량 목록 null이거나 빈배열이면 구매를 진행하지않습니다")
    private List<TicketPurchaseItem> ticketItems;

    @Schema(description = "적용할 할인 ID. 할인 미적용 시 null")
    private Long discountId;

    /**
     * 예매자(실제 관람자) 정보 4개 필드는 전부 필수다 — 결제하는 로그인 회원 본인과 다를 수 있고(예: 대리
     * 예매), 현장 본인확인·티켓 수령에 실제로 쓰이는 값이라 본인인증 여부와 무관하게 항상 요청으로 받는다
     * (회원 정보로 대체하지 않는다). 하나라도 비어 있으면 400 Bad Request로 거부된다.
     */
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

    @Override
    public Long getRefId() {
        return performanceId;
    }

    // v1의 할인은 주문 전체에 하나라, 모든 줄에 같은 할인을 건다.
    @Override
    public List<TicketPurchaseLine> toPurchaseLines() {
        if (ticketItems == null) {
            return List.of();
        }
        return ticketItems.stream()
                .map(item -> new TicketPurchaseLine(item.getTicketType(), item.getCount(), discountId))
                .toList();
    }
}

package com.yeogong.demo.ticket.dto;

import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.entity.Discount;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@Schema(description = "할인 정보")
public class DiscountDto {

    @Schema(description = "할인 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;

    @Schema(description = "할인명 (최대 50바이트)", example = "학생 할인")
    private String discountName;

    @Schema(description = "할인 타입 (PERCENT: % 할인, FIXED: 고정 금액 할인)")
    private DiscountType discountType;

    @Schema(description = "할인 값 (PERCENT이면 할인율, FIXED이면 할인 금액)", example = "10")
    private String discountValue;

    public static DiscountDto from(Discount discount) {
        return DiscountDto.builder()
                .id(discount.getId())
                .discountName(discount.getDiscountName())
                .discountType(discount.getDiscountType())
                .discountValue(discount.getDiscountValue())
                .build();
    }
}

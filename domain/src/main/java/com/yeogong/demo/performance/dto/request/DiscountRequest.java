package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.ticket.DiscountType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "할인 등록 요청")
public class DiscountRequest {

    @NotBlank
    @Schema(description = "할인명 (최대 50바이트)", example = "학생 할인")
    private String discountName;

    @NotNull
    @Schema(description = "할인 타입 (PERCENT: % 할인, FIXED: 고정 금액 할인)")
    private DiscountType discountType;

    @NotBlank
    @Schema(description = "할인 값. PERCENT이면 할인율(예: \"10\" → 10%), FIXED이면 할인 금액(예: \"5000\" → 5000원)", example = "10")
    private String discountValue;
}

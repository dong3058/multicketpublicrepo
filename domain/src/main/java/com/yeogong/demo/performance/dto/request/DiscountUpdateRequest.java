package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.ticket.DiscountType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "할인 수정 요청 (diff 패턴). 삭제·수정·신규 추가되는 항목만 포함")
public class DiscountUpdateRequest {

    @Schema(description = "변경·삭제할 할인 id(상세 응답 discounts[].id). null이면 신규")
    private Long discountId;

    @Schema(description = "할인명 (최대 50바이트)", example = "학생 할인")
    private String discountName;

    @Schema(description = "할인 타입 (PERCENT: % 할인, FIXED: 고정 금액 할인)")
    private DiscountType discountType;

    @Schema(description = "할인 값. PERCENT이면 할인율, FIXED이면 할인 금액", example = "10")
    private String discountValue;

    @Schema(description = "삭제 여부. 삭제할 항목만 true")
    private boolean deleted;
}

package com.yeogong.demo.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "주문 목록 페이지 응답")
public class ResponseOrderDto {

    @Schema(description = "주문 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    List<OrderListDto> orderListDtoList;

    @Schema(description = "다음 페이지 존재 여부", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
    Boolean hasNext;

    public ResponseOrderDto(List<OrderListDto> orderListDtoList, Boolean hasNext) {
        this.orderListDtoList = orderListDtoList;
        this.hasNext = hasNext;
    }
}

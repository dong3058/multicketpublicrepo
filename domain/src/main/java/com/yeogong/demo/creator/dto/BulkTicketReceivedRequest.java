package com.yeogong.demo.creator.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

@Schema(description = "일괄 티켓 수령 처리 요청 (task.md 6-6)")
public record BulkTicketReceivedRequest(

        @NotEmpty(message = "주문 ID 목록은 비어있을 수 없습니다.")
        @Schema(description = "수령 처리할 주문 ID 목록", example = "[1, 2, 3]")
        List<Long> orderIds
) {}

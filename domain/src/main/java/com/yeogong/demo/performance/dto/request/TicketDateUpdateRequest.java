package com.yeogong.demo.performance.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "회차 수정 요청 (diff 패턴). 추가·변경·삭제되는 회차만 포함한다")
public class TicketDateUpdateRequest {

    @Schema(description = "변경·삭제할 회차 id(상세 응답 ticketDates[].id). null이면 신규 회차")
    private Long ticketDateId;

    @Schema(description = "회차 일시. 신규·변경 시 필수, 삭제 시 생략 가능", example = "2026-11-01T19:30:00")
    private LocalDateTime enableDate;

    @Schema(description = "삭제할 회차만 true")
    private boolean deleted;
}

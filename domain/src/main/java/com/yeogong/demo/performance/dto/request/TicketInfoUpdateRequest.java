package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.ticket.TicketType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "티켓 종류 수정 요청 (diff 패턴). 추가·변경·삭제되는 항목만 포함한다")
public class TicketInfoUpdateRequest {

    @Schema(description = "변경·삭제할 티켓 종류 id(상세 응답 ticketInfos[].id). null이면 신규")
    private Long ticketInfoId;  // null → 신규 등록
    @Schema(description = "티켓 타입. 신규·변경 시 필수(변경이 없으면 기존 값), 삭제 시 생략 가능")
    private TicketType ticketType;
    @Schema(description = "가격. 신규·변경 시 필수(변경이 없으면 기존 값), 삭제 시 생략 가능")
    private Long price;
    @Schema(description = "삭제할 항목만 true")
    private boolean deleted;    // true → 해당 티켓 정보 삭제
}

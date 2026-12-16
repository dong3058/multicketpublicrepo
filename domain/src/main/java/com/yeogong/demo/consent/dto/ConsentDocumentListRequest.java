package com.yeogong.demo.consent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// task.md 추가 지시(2차) 1번 — 관리자단 약관 문서 목록 조회는 커서 기반으로 한다. 타입당 현재
// 버전은 하나뿐이라(GET /consent-document로 충분) 이 API는 폐기된 과거 버전까지 포함한 전체
// 이력 조회용이다.
@Getter
@Setter
@NoArgsConstructor
@Schema(description = "약관 문서 목록 조회 요청 (커서 페이지네이션, 관리자단)")
public class ConsentDocumentListRequest {

    @Min(0)
    @Schema(description = "커서 ID — 직전 응답 마지막 항목 ID (첫 페이지는 0)", example = "0")
    private Long cursorId = 0L;
}

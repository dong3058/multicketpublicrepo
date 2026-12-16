package com.yeogong.demo.performance.festival.controller;

import com.yeogong.demo.performance.festival.dto.FestivalCardResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformancePageResponse;
import com.yeogong.demo.performance.festival.service.FestivalGroupService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

@Tag(name = "Festival", description = "연극제·축제 탭 API")
@RestController
@RequiredArgsConstructor
@Validated
@RequestMapping("/festivals")
public class FestivalController {

    private final FestivalGroupService festivalGroupService;

    @Operation(summary = "연극제·축제 탭 목록",
            description = "같은 축제·같은 연도의 축제 공연을 묶은 항목 전체를 공연 기간 시작일 순으로 한 번에 내려줍니다(페이지 없음).\n\n" +
                    "- **performanceCount가 2 이상**이면 축제 카드입니다. 카드를 누르면 `GET /api/v1/festivals/{groupId}/performances`로 공연 목록을 조회합니다.\n" +
                    "- **performanceCount가 1**이면 카드 없이 공연 한 건으로 보여줍니다. `singlePerformanceId`로 공연 상세를 조회합니다.\n" +
                    "- 마지막 공연 종료일이 오늘 이후인 항목만 나옵니다. 관리자가 숨긴 카드는 나오지 않습니다.\n" +
                    "- 목록이 비어 있으면 진행 중·예정 축제가 없는 것이므로 안내 문구를 띄웁니다.\n\n" +
                    "**인증 불필요**")
    @ApiResponse(responseCode = "200", description = "조회 성공")
    @GetMapping
    public ResponseEntity<List<FestivalCardResponse>> getCards() {
        return ResponseEntity.ok(festivalGroupService.getCards());
    }

    @Operation(summary = "축제 카드 안 공연 목록",
            description = "카드에 묶인 공연 중 종료되지 않은 공연을 공연중(ONGOING) → 공연예정(UPCOMING) 순으로 내려줍니다. " +
                    "같은 상태끼리는 시작일 순입니다.\n\n" +
                    "**커서 기반 페이지네이션** — 첫 페이지는 cursorStartAt·cursorId를 둘 다 생략합니다. 다음 페이지는 응답의 " +
                    "nextCursorStartAt·nextCursorId를 그대로 cursorStartAt·cursorId로 보냅니다. 둘 중 하나만 보내면 400입니다.\n\n" +
                    "관리자가 다른 카드로 합친 예전 카드 id로 호출하면 합쳐진 카드의 공연을 내려줍니다. " +
                    "숨긴 카드나 없는 카드는 404입니다.\n\n" +
                    "**인증 불필요**")
    @ApiResponse(responseCode = "200", description = "조회 성공")
    @ApiResponse(responseCode = "400", description = "cursorStartAt·cursorId 중 하나만 보낸 경우")
    @ApiResponse(responseCode = "404", description = "없거나 숨긴 카드")
    @GetMapping("/{groupId}/performances")
    public ResponseEntity<FestivalPerformancePageResponse> getPerformances(
            @Parameter(description = "축제 카드 id (탭 목록의 groupId)", example = "15")
            @PathVariable Long groupId,
            @Parameter(description = "이전 응답의 nextCursorStartAt (첫 페이지는 생략)", example = "2026-11-26T00:00:00")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime cursorStartAt,
            @Parameter(description = "이전 응답의 nextCursorId (첫 페이지는 생략)", example = "123")
            @RequestParam(required = false) Long cursorId,
            @Parameter(description = "페이지 크기(1~50)", example = "20")
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ResponseEntity.ok(festivalGroupService.getPerformances(groupId, cursorStartAt, cursorId, size));
    }
}

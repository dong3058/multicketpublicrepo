package com.yeogong.demo.admin;

import com.yeogong.demo.performance.festival.dto.FestivalAdminCardPageResponse;
import com.yeogong.demo.performance.festival.dto.FestivalAdminCardResponse;
import com.yeogong.demo.performance.festival.dto.FestivalHiddenRequest;
import com.yeogong.demo.performance.festival.dto.FestivalMergeRequest;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceGroupResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceMoveRequest;
import com.yeogong.demo.performance.festival.service.FestivalGroupService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Admin Festival", description = "관리자 연극제·축제 카드 API (MASTER 권한 필요)")
@RestController
@RequiredArgsConstructor
@Validated
@RequestMapping("/admin/festivals")
public class FestivalAdminController {

    private final FestivalGroupService festivalGroupService;

    @Operation(summary = "축제 카드 목록(관리자)",
            description = "숨긴 카드까지 포함해 최근 생성순(id 내림차순)으로 내려줍니다. 공연이 없는 카드(합치기로 공연을 모두 내보낸 카드 포함)는 빠집니다. " +
                    "공연이 1편인 항목(performanceCount=1)도 함께 나옵니다.\n\n" +
                    "**커서 기반 페이지네이션** — 첫 페이지는 cursorId를 생략하고, 다음 페이지는 응답의 nextCursorId를 cursorId로 보냅니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공")
    @GetMapping
    public ResponseEntity<FestivalAdminCardPageResponse> getCards(
            @Parameter(description = "이전 응답의 nextCursorId (첫 페이지는 생략)", example = "15")
            @RequestParam(required = false) Long cursorId,
            @Parameter(description = "페이지 크기(1~100)", example = "50")
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok(festivalGroupService.getAdminCards(cursorId, size));
    }

    @Operation(summary = "축제 카드 숨기기/다시 보이기",
            description = "hidden=true면 사용자 연극제·축제 탭에서 빠집니다. 숨김은 매일 묶음 재계산 뒤에도 유지됩니다.")
    @ApiResponse(responseCode = "200", description = "변경 성공 — 변경된 카드")
    @ApiResponse(responseCode = "400", description = "hidden 값이 없는 경우")
    @ApiResponse(responseCode = "404", description = "없는 카드")
    @PatchMapping("/{groupId}/hidden")
    public ResponseEntity<FestivalAdminCardResponse> updateHidden(@Parameter(description = "축제 카드 id", example = "15")
                                                                  @PathVariable Long groupId,
                                                                  @RequestBody @Valid FestivalHiddenRequest request) {
        return ResponseEntity.ok(festivalGroupService.updateHidden(groupId, request.hidden()));
    }

    @Operation(summary = "두 축제 카드 합치기",
            description = "경로 카드의 공연을 모두 targetGroupId 카드로 옮기고 두 카드의 기간·포스터·공연 수를 다시 계산합니다. " +
                    "카드끼리 합치는 것이 아니라 공연 소속만 바꿉니다. " +
                    "표기가 갈라진 같은 축제(예: 심야N국제연극제 / 심야N연극제)나 12월~1월에 걸쳐 연도별로 갈라진 축제에 씁니다. " +
                    "옮긴 소속은 매일 묶음 재계산 뒤에도 유지되지만, 이후 경로 카드 쪽으로 새로 수집되는 공연은 경로 카드에 붙습니다. " +
                    "응답은 공연을 옮겨 받은 대상 카드입니다.")
    @ApiResponse(responseCode = "200", description = "합치기 성공 — 공연을 옮겨 받은 대상 카드")
    @ApiResponse(responseCode = "400", description = "같은 카드끼리 합치려는 경우, targetGroupId가 없는 경우")
    @ApiResponse(responseCode = "404", description = "없는 카드")
    @PostMapping("/{groupId}/merge")
    public ResponseEntity<FestivalAdminCardResponse> merge(@Parameter(description = "공연을 내보낼 카드 id", example = "21")
                                                           @PathVariable Long groupId,
                                                           @RequestBody @Valid FestivalMergeRequest request) {
        return ResponseEntity.ok(festivalGroupService.merge(groupId, request.targetGroupId()));
    }

    @Operation(summary = "공연 한 편의 소속 축제 카드 바꾸기",
            description = "축제 공연 한 편을 targetGroupId 카드로 옮기고 옮기기 전·후 카드 값을 다시 계산합니다. " +
                    "공연명의 축제명 부분(앞쪽 \"제N회\" 포함)은 옮긴 카드의 축제명·회차로 바뀝니다(예: \"제3회 A연극제 햄릿\" → \"제16회 B연극제 햄릿\"). " +
                    "카드 이름이 묶음 키의 축제명과 다른 카드(공연 한 편짜리 카드 등)로 옮기면 공연명은 그대로 둡니다. " +
                    "옮긴 소속은 매일 묶음 재계산 뒤에도 유지됩니다. 되돌리려면 원래 카드로 다시 옮깁니다.")
    @ApiResponse(responseCode = "200", description = "변경 성공 — 공연의 지금 카드와 바뀐 공연명")
    @ApiResponse(responseCode = "400", description = "이미 그 카드에 속한 공연인 경우, targetGroupId가 없는 경우, 바뀐 공연명이 255자를 넘는 경우")
    @ApiResponse(responseCode = "404", description = "없는 카드이거나 축제 공연이 아닌 경우")
    @ApiResponse(responseCode = "409", description = "다른 요청이 먼저 이 공연의 소속을 바꾼 경우")
    @PostMapping("/performances/{performanceId}/move")
    public ResponseEntity<FestivalPerformanceGroupResponse> movePerformance(
            @Parameter(description = "공연 id", example = "1203") @PathVariable Long performanceId,
            @RequestBody @Valid FestivalPerformanceMoveRequest request) {
        return ResponseEntity.ok(festivalGroupService.movePerformance(performanceId, request.targetGroupId()));
    }
}

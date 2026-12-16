package com.yeogong.demo.block.controller;

import com.yeogong.demo.block.dto.BlockCursorResponse;
import com.yeogong.demo.block.service.BlockService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Block", description = "공연 차단 API — 추가/조회/해제 전부 이 컨트롤러 하나에서만 이뤄집니다(신고와는 무관).")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/blocks")
public class BlockController {

    private final BlockService blockService;

    @Operation(summary = "공연 차단 추가",
            description = "창작자가 직접 등록한 공연(KOPIS 연동이 아닌 공연)만 차단할 수 있습니다. " +
                    "KOPIS 연동 공연을 차단 대상으로 지정하면 400으로 거부됩니다. 이미 차단된 항목이면 그대로 유지됩니다.")
    @ApiResponse(responseCode = "200", description = "추가 성공")
    @PostMapping("/{performanceId}")
    public ResponseEntity<Void> block(
            @Parameter(description = "차단할 공연 ID", required = true, example = "1")
            @PathVariable Long performanceId) {
        blockService.block(performanceId);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "내 차단 목록 조회 (cursor)",
            description = "내가 차단한 공연 목록을 조회합니다. blockId 최신순으로 정렬되며, " +
                    "cursorId는 직전 응답 마지막 항목의 blockId를 전달합니다(첫 페이지는 생략).")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = BlockCursorResponse.class)))
    @GetMapping
    public ResponseEntity<BlockCursorResponse> getMyBlocks(
            @Parameter(description = "커서 — 직전 응답 마지막 항목의 blockId (첫 페이지는 생략)", example = "42")
            @RequestParam(required = false) Long cursorId) {
        return ResponseEntity.ok(blockService.getMyBlocks(cursorId));
    }

    @Operation(summary = "공연 차단 해제", description = "차단된 공연을 다시 노출되도록 해제합니다.")
    @ApiResponse(responseCode = "200", description = "해제 성공")
    @DeleteMapping("/{performanceId}")
    public ResponseEntity<Void> unblock(
            @Parameter(description = "차단 해제할 공연 ID", required = true, example = "1")
            @PathVariable Long performanceId) {
        blockService.unblock(performanceId);
        return ResponseEntity.ok().build();
    }
}

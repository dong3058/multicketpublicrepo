package com.yeogong.demo.creator.draft;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * task.md 6-7 — 공연 등록 임시저장(draft) API. 창작자 1명당 draft 1개(upsert)만 관리한다.
 */
@Tag(name = "Creator", description = "크리에이터 공연 관리 API (CREATOR / MASTER 권한 필요)")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/creator/draft")
public class PerformanceDraftController {

    private final PerformanceDraftService performanceDraftService;

    @Operation(summary = "공연 등록 임시저장 조회",
            description = "본인의 공연 등록 임시저장 내용을 조회합니다. 저장된 draft가 없으면 본문이 " +
                    "null인 200 응답을 반환합니다(오류 아님).")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = PerformanceDraftResponse.class)))
    @GetMapping
    public ResponseEntity<PerformanceDraftResponse> get() {
        return ResponseEntity.ok(performanceDraftService.get());
    }

    @Operation(summary = "공연 등록 임시저장",
            description = "본인의 공연 등록 임시저장 내용을 저장합니다. 이미 저장된 draft가 있으면 " +
                    "내용을 그대로 덮어씁니다(upsert) — 창작자 1명당 draft는 항상 최대 1개입니다.")
    @ApiResponse(responseCode = "200", description = "저장 성공",
            content = @Content(schema = @Schema(implementation = PerformanceDraftResponse.class)))
    @PutMapping
    public ResponseEntity<PerformanceDraftResponse> save(@RequestBody @Valid PerformanceDraftRequest request) {
        return ResponseEntity.ok(performanceDraftService.save(request));
    }

    @Operation(summary = "공연 등록 임시저장 삭제",
            description = "본인의 공연 등록 임시저장 내용을 삭제합니다. 등록이 실제로 완료된 뒤 " +
                    "프론트가 명시적으로 호출해 정리하는 용도입니다. 저장된 draft가 없어도 오류 없이 200을 반환합니다.")
    @ApiResponse(responseCode = "200", description = "삭제 성공")
    @DeleteMapping
    public ResponseEntity<Void> delete() {
        performanceDraftService.delete();
        return ResponseEntity.ok().build();
    }
}

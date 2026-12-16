package com.yeogong.demo.performance.controller;

import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetailV2;
import com.yeogong.demo.performance.service.PerformanceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * v2 전용 공연 조회 — 지역 필드가 area 대신 region인 것만 v1과 다르다(#138).
 * v1({@link PerformanceController})은 1.0.0 베이스라인 계약을 유지하므로 건드리지 않는다.
 * {@code /api/v2}는 {@link com.yeogong.demo.config.web.ApiVersionPathConfig}가 전역으로 붙이는
 * {@code /api/v1} 대상에서 이 클래스를 제외하고, 여기서 직접 전체 경로를 명시한다
 * (api-versioning 스킬 참고).
 */
@Tag(name = "Performance V2", description = "공연 API (v2 — 지역 필드가 region)")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v2/performances")
public class PerformanceV2Controller {

    private final PerformanceService performanceService;
    private final MemberService memberService;

    @Operation(summary = "공연 상세 조회 (v2)",
            description = "v1(`GET /api/v1/performances/{id}`)과 같은 정보를 조회하되, 지역 필드가 " +
                    "`area`가 아니라 `region`입니다(#138).\n\n" +
                    "**인증 선택적** — 비로그인으로도 접근할 수 있습니다. " +
                    "로그인한 경우 Authorization 헤더(Bearer JWT)를 첨부하면 isFavorite이 채워집니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = PerformanceDetailV2.class)))
    @GetMapping("/{id}")
    public ResponseEntity<PerformanceDetailV2> getPerformanceDetail(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable(name = "id") Long id) {
        Long memberId = memberService.securityMemberIdOrNull();
        return ResponseEntity.ok(performanceService.getPerformanceDetailV2(id, memberId));
    }
}

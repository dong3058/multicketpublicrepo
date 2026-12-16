package com.yeogong.demo.admin;

import com.yeogong.demo.admin.dto.AdminPerformanceDetailResponseV2;
import com.yeogong.demo.admin.service.AdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * v2 전용 관리자 엔드포인트 — v1({@link AdminController})에 있는 지역(area→region, #138) breaking
 * 변경만 모아둔다(api-versioning 스킬 참고).
 */
@Tag(name = "Admin V2", description = "관리자 API (v2 — 지역 필드가 region, MASTER 권한 필요)")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v2/admin")
public class AdminV2Controller {

    private final AdminService adminService;

    @Operation(summary = "공연 상세 조회 (관리자, v2)",
            description = "v1(`GET /api/v1/admin/performance/detail`)과 같은 정보를 조회하되, 지역 필드가 " +
                    "`area`가 아니라 `region`입니다(#138).",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AdminPerformanceDetailResponseV2.class)))
    @GetMapping("/performance/detail")
    public ResponseEntity<AdminPerformanceDetailResponseV2> getPerformanceDetail(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @RequestParam Long performanceId) {
        return ResponseEntity.ok(adminService.getPerformanceDetailV2(performanceId));
    }
}

package com.yeogong.demo.appversion.controller;

import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.appversion.service.AppVersionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// task.md 6번 — 현재 버전 조회 공개 API. 로그인 여부와 무관하게 호출 가능해야 한다(앱 기동 직후,
// 인증 인프라 장애 상황에서도 강제 업데이트 여부를 판단할 수 있어야 하므로 /notice/urgent와 동일한
// 이유로 SecurityConfig.freePath / JwtAuthPathPolicy.FREE_PASS_PATH에 등록돼 있다).
@Tag(name = "AppVersion", description = "앱 버전 조회 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/app-version")
public class AppVersionController {

    private final AppVersionService appVersionService;

    @Operation(
            summary = "현재 버전 조회",
            description = "해당 플랫폼(IOS/ANDROID)에 등록된 버전 중 적용일자가 가장 최근인 것을 반환합니다."
    )
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AppVersionResponse.class)))
    @ApiResponse(responseCode = "404", description = "해당 플랫폼에 등록된 버전이 없음")
    @GetMapping("/current")
    public ResponseEntity<AppVersionResponse> getCurrentVersion(
            @Parameter(description = "플랫폼", required = true, example = "IOS")
            @RequestParam AppPlatform platform) {
        return ResponseEntity.ok(appVersionService.getCurrentVersion(platform));
    }
}
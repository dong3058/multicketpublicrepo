package com.yeogong.demo.appversion.dto;

import com.yeogong.demo.appversion.AppPlatform;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;

import java.time.LocalDate;

// task.md "appversion등록시에 semver에 따라서 등록을 가능하게 만들고 version값은 유일하게 만든다" —
// 관리자가 semver(MAJOR.MINOR.PATCH) 문자열을 직접 입력한다. 형식 검증은 여기서 1차로(@Pattern),
// 같은 플랫폼 내 유일성 검증은 AppVersionService.registerVersion에서 한다(DB 조회가 필요해 이
// 요청 DTO 단계에서는 할 수 없음).
@Getter
public class AppVersionCreateRequest {

    @NotNull
    @Schema(description = "대상 플랫폼", example = "IOS")
    private AppPlatform platform;

    @NotBlank
    @Pattern(regexp = "^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)$",
            message = "버전은 semver 형식(MAJOR.MINOR.PATCH, 예: 1.2.3)을 따라야 합니다.")
    @Schema(description = "등록할 버전 (semver, MAJOR.MINOR.PATCH). 같은 플랫폼 내에서 유일해야 한다.", example = "1.2.3")
    private String version;

    @NotNull
    @Schema(description = "적용일자", example = "2026-08-18")
    private LocalDate appliedDate;

    @Schema(description = "업데이트 내역")
    private String updateNote;
}

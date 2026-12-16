package com.yeogong.demo.banner;

import com.yeogong.demo.banner.dto.BannerListResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Banner", description = "홈 배너 조회 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/banner")
public class BannerController {

    private final BannerService bannerService;

    @Operation(
            summary = "홈 배너 목록 조회",
            description = """
                    홈 하단 배너 캐러셀에 노출할 배너 목록을 반환합니다. 로그인 여부와 무관하게 호출할
                    수 있으며, 현재 시각이 노출 기간(exposureStartDate~exposureEndDate)에 걸리는
                    배너만 displayOrder 오름차순으로 반환합니다. 해당하는 배너가 없으면 빈 배열을
                    200으로 반환합니다(에러 아님).
                    """
    )
    @ApiResponse(responseCode = "200", description = "조회 성공(노출 중인 배너가 없으면 빈 배열)",
            content = @Content(schema = @Schema(implementation = BannerListResponse.class)))
    @GetMapping
    public ResponseEntity<BannerListResponse> getPublicList() {
        return ResponseEntity.ok(bannerService.getPublicList());
    }
}

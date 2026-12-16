package com.yeogong.demo.favorite.controller;

import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.dto.FavoriteCursorResponse;
import com.yeogong.demo.favorite.service.FavoriteService;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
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

@Tag(name = "Favorite", description = "공연 즐겨찾기 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/favorites")
public class FavoriteController {

    private final FavoriteService favoriteService;

    @Operation(summary = "즐겨찾기 추가",
            description = "국내 공연 또는 해외 공연을 즐겨찾기에 추가합니다. 이미 추가된 항목이면 그대로 유지됩니다. " +
                    "performanceType=PERFORMANCE면 refId는 국내 Performance ID, OVERSEA면 refId는 해외 공연 묶음 ID(해외 목록 응답의 id)입니다.")
    @ApiResponse(responseCode = "200", description = "추가 성공")
    @PostMapping("/{performanceType}/{refId}")
    public ResponseEntity<Void> addFavorite(
            @Parameter(description = "대상 종류", required = true, example = "PERFORMANCE")
            @PathVariable PerformanceType performanceType,
            @Parameter(description = "대상 ID (PERFORMANCE=Performance.id, OVERSEA=해외 공연 묶음 id — 해외 목록 응답의 id)", required = true, example = "1")
            @PathVariable Long refId) {
        favoriteService.addFavorite(refId, performanceType);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "즐겨찾기 삭제", description = "국내 공연 또는 해외 공연을 즐겨찾기에서 삭제합니다.")
    @ApiResponse(responseCode = "200", description = "삭제 성공")
    @DeleteMapping("/{performanceType}/{refId}")
    public ResponseEntity<Void> deleteFavorite(
            @Parameter(description = "대상 종류", required = true, example = "PERFORMANCE")
            @PathVariable PerformanceType performanceType,
            @Parameter(description = "대상 ID (PERFORMANCE=Performance.id, OVERSEA=해외 공연 묶음 id — 해외 목록 응답의 id)", required = true, example = "1")
            @PathVariable Long refId) {
        favoriteService.deleteFavorite(refId, performanceType);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "내 즐겨찾기 목록 조회 (cursor)",
            description = "performanceType으로 국내(PERFORMANCE)/해외(OVERSEA)를 먼저 선택해 조회합니다. " +
                    "PERFORMANCE는 genre·region을 필터로 쓸 수 있고(각각 선택, 동시 적용 가능), " +
                    "OVERSEA는 countryTag 하나만 필터로 씁니다(genre·region은 무시됨). " +
                    "favoriteId 최신순으로 정렬되며, cursorId는 직전 응답 마지막 항목의 favoriteId를 전달합니다(첫 페이지는 생략).")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = FavoriteCursorResponse.class)))
    @GetMapping
    public ResponseEntity<FavoriteCursorResponse> getMyFavorites(
            @Parameter(description = "조회 대상 — 국내(PERFORMANCE)/해외(OVERSEA)", required = true, example = "PERFORMANCE")
            @RequestParam PerformanceType performanceType,
            @Parameter(description = "장르 필터 — performanceType=PERFORMANCE에서만 적용", example = "MUSICAL")
            @RequestParam(required = false) GenreType genre,
            @Parameter(description = "지역 필터 — performanceType=PERFORMANCE에서만 적용", example = "CAPITAL")
            @RequestParam(required = false) Region region,
            @Parameter(description = "국가 태그 필터 — performanceType=OVERSEA에서만 적용", example = "EU")
            @RequestParam(required = false) CountryTag countryTag,
            @Parameter(description = "커서 — 직전 응답 마지막 항목의 favoriteId (첫 페이지는 생략)", example = "42")
            @RequestParam(required = false) Long cursorId) {
        return ResponseEntity.ok(favoriteService.getMyFavorites(performanceType, genre, region, countryTag, cursorId));
    }
}

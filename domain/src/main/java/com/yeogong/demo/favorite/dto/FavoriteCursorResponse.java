package com.yeogong.demo.favorite.dto;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;

@Getter
@RequiredArgsConstructor
@Schema(description = "즐겨찾기 커서 페이지네이션 응답")
public class FavoriteCursorResponse {

    @Schema(description = "즐겨찾기 목록 (favoriteId 최신순)", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<FavoriteItemDto> items;

    @Schema(description = "다음 페이지 존재 여부", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    // task.md 5-2 — genre/region/countryTag는 쿼리 파라미터로는 이미 받고 있는데 응답에는 그 값이
    // 없었다. 요청 시 실제로 적용된 필터 값을 그대로 되돌려준다(performanceType=PERFORMANCE면
    // genre/region만, OVERSEA면 countryTag만 채워지고 나머지는 null).
    @Schema(description = "적용된 장르 필터 (PERFORMANCE 조회에서만 채워짐)")
    private final GenreType appliedGenre;

    @Schema(description = "적용된 지역 필터 (PERFORMANCE 조회에서만 채워짐)")
    private final Region appliedRegion;

    @Schema(description = "적용된 국가 태그 필터 (OVERSEA 조회에서만 채워짐)")
    private final CountryTag appliedCountryTag;
}

package com.yeogong.demo.admin.dto;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.Region;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Schema(description = "관리자 공연 목록 조회 요청")
public class AdminPerformanceListRequest {

    @Schema(description = "커서 ID — 직전 응답 마지막 항목의 ID를 그대로 전달 (첫 페이지는 0)", example = "0")
    @Min(0)
    private Long cursorId = 0L;

    @Schema(description = "장르 필터", example = "MUSICAL")
    private GenreType genre;

    @Schema(description = "지역 필터 (시/도 단위, 광주·전남만 GWANGJU_JEONNAM 하나로 통합). " +
            "대학로 공연만 보려면 region이 아니라 genre=DAEHAKRO 사용")
    private Region region;

    @Schema(description = "삭제 여부 필터 (true: 삭제된 공연만, false: 활성 공연만)", example = "false")
    private Boolean deleted;

    @Schema(description = "크리에이터 회원 ID 필터", example = "5")
    private Long memberId;

    @Schema(description = "공연 제목 검색 키워드", example = "오페라")
    private String title;
}

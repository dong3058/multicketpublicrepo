package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.PerformanceSort;
import com.yeogong.demo.performance.dto.Region;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@Schema(description = "공연 목록 커서 기반 페이지 조회 요청")
public class PerformancePageRequest {

    @Schema(
            description = "커서 ID — 직전 응답의 cursorId를 그대로 전달 (첫 페이지는 0)",
            example = "0"
    )
    @Min(0)
    private Long cursorId = 0L;

    @Schema(description = "정렬 기준 — 생략하면 IMMINENT(시작일 가까운 순). " +
            "다음 페이지에는 같은 sort와 함께 직전 응답의 cursor 값들을 그대로 보내야 한다.",
            example = "IMMINENT")
    private PerformanceSort sort = PerformanceSort.IMMINENT;

    @Schema(description = "커서 시작일 — sort=IMMINENT일 때 직전 응답의 cursorStartDate (첫 페이지는 생략)",
            example = "2025-01-05T19:00:00")
    private LocalDateTime cursorStartDate;

    @Schema(description = "커서 가격 — sort=PRICE_ASC일 때 직전 응답의 cursorPrice (첫 페이지는 생략)",
            example = "15000")
    @Min(0)
    private Long cursorPrice;

    @Schema(description = "검색 키워드 (제목 또는 장소명)", example = "레미제라블")
    private String keyword;

    @Schema(description = "장르 필터 (PLAY / MUSICAL / CHILDREN_FAMILY / SCHOOL / FESTIVAL)", example = "MUSICAL")
    private GenreType genre;

    @Schema(description = "지역 필터 (시/도 단위, 광주·전남만 GWANGJU_JEONNAM 하나로 통합). " +
            "대학로 공연만 보려면 region이 아니라 genre=DAEHAKRO 사용")
    private Region region;

    @Schema(description = "공연 시작일 필터 — 이 날짜 이후인 공연만 조회", example = "2025-01-01T00:00:00")
    private LocalDateTime startDate;

    @Schema(description = "공연 시작일 필터 — 이 날짜 이전인 공연만 조회", example = "2025-12-31T23:59:59")
    private LocalDateTime endDate;

    @Schema(description = "오픈런 공연 여부 필터", example = "false")
    private Boolean isOpenRun;

    @Schema(description = "가격 상한 필터 — 이 값 이하인 공연만 조회 (performance.price 는 티켓 최솟값). " +
            "무료 공연만 조회하고 싶은 경우 이 값을 0으로 설정해 주세요.",
            example = "50000")
    private Long price;
}

package com.yeogong.demo.performance.overseas.dto;

import com.yeogong.demo.performance.overseas.domain.CountryTag;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@Schema(description = "해외 공연 목록 커서 기반 페이지 조회 요청")
public class OverseaPageRequest {

    @Schema(description = "커서 ID — 직전 응답의 cursorId를 그대로 전달 (첫 페이지는 0)", example = "0")
    @Min(0)
    private Long cursorId = 0L;

    // task.md 2·3번 — 정렬 기준이 id가 아니라 startDate(내림차순)라, cursorId 하나만으로는 다음
    // 페이지를 정할 수 없다(PerformanceController의 imminent 커서와 동일한 이유·동일한 패턴, 방향만
    // 반대). 응답 목록 마지막 항목의 startDate를 그대로 다음 요청에 실어 보내면 된다. 첫 페이지는
    // cursorId=0과 마찬가지로 생략.
    @Schema(description = "커서 시작일 — 직전 응답의 cursorStartDate를 그대로 전달 (첫 페이지는 생략). 공연 시작일 기준이며 예매 시작일이 아니다", example = "2025-06-01")
    private LocalDate cursorStartDate;

    @Schema(description = "검색 키워드 (공연명 또는 도시명)", example = "London")
    private String keyword;

    @Schema(description = "국가 필터 태그 (US / GB / EU / ETC)", example = "EU")
    private CountryTag countryTag;

    @Schema(description = "공연 시작일 필터 — 이 날짜 이후인 공연만 조회. 기간 필터를 쓰려면 endDate와 함께 둘 다 보내야 한다",
            example = "2025-01-01T00:00:00")
    private LocalDateTime startDate;

    @Schema(description = "공연 시작일 필터 — 이 날짜 이전인 공연만 조회. 기간 필터를 쓰려면 startDate와 함께 둘 다 보내야 한다",
            example = "2025-12-31T23:59:59")
    private LocalDateTime endDate;

    // task.md 3번 — 기간 필터는 시작·끝 둘 다 있어야 의미가 있다(둘 중 하나만 오면 400). 둘 다
    // 없으면(기간 미지정) 2번 케이스로 처리된다.
    @Schema(hidden = true)
    @AssertTrue(message = "기간 필터는 startDate/endDate를 함께 보내야 합니다")
    public boolean isDateRangeValid() {
        return (startDate == null) == (endDate == null);
    }
}

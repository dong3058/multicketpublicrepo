package com.yeogong.demo.creator.dto;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.Performance;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "크리에이터 공연 목록 항목")
public class CreatorPerformanceDto {

    @Schema(description = "공연 ID", example = "1")
    private Long performanceId;

    @Schema(description = "공연 제목", example = "레미제라블")
    private String title;

    @Schema(description = "공연 시작일 — 순수 첫공연 날짜", example = "2024-07-01T19:00:00")
    private LocalDateTime startDate;

    @Schema(description = "공연 종료일 — 입력 필드 아님. enableDates(회차) 중 가장 마지막 날짜로 서버가 자동 계산한다",
            example = "2024-08-31T21:00:00")
    private LocalDateTime endDate;

    @Schema(description = "포스터 이미지 URL", example = "https://cdn.example.com/poster.jpg")
    private String posterImageUrl;

    @Schema(description = "장르 목록", example = "[\"MUSICAL\"]")
    private List<GenreType> genres;

    @Schema(description = "공연 장소명", example = "예술의전당 오페라극장")
    private String venueName;

    @Schema(description = "등록 일시", example = "2024-01-01T00:00:00")
    private LocalDateTime createDate;

    @Schema(description = "수정 일시", example = "2024-06-01T12:00:00")
    private LocalDateTime updateDate;

    @Builder
    public CreatorPerformanceDto(Long performanceId, String title, LocalDateTime startDate, LocalDateTime endDate,
                                 String posterImageUrl, List<GenreType> genres, String venueName,
                                 LocalDateTime createDate, LocalDateTime updateDate) {
        this.performanceId = performanceId;
        this.title = title;
        this.startDate = startDate;
        this.endDate = endDate;
        this.posterImageUrl = posterImageUrl;
        this.genres = genres;
        this.venueName = venueName;
        this.createDate = createDate;
        this.updateDate = updateDate;
    }

    // task.md 6-2 — 시안 카드에 필요한 포스터·장르·장소를 목록 응답 자체에 포함시켜, 앱이
    // 항목마다 GET /creator/detail/{id}를 추가 호출하지 않도록 한다(N+1 제거).
    public static CreatorPerformanceDto from(Performance p) {
        return CreatorPerformanceDto.builder()
                .performanceId(p.getId())
                .title(p.getTitle())
                .startDate(p.getStart_date())
                .endDate(p.getEnd_date())
                .posterImageUrl(p.getPosterUrl())
                .genres(p.getGenreAssociations().stream()
                        .map(ga -> ga.getGenre().getGenreType())
                        .toList())
                .venueName(p.getVenue_name())
                .createDate(p.getCreateDate())
                .updateDate(p.getUpdateDate())
                .build();
    }
}

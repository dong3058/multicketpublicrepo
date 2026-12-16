package com.yeogong.demo.performance.dto.reponse;

import com.yeogong.demo.genre.CollectedGenrePolicy;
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
@Schema(description = "공연 목록 항목")
public class PerformanceListDto {

    @Schema(description = "공연 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;

    @Schema(description = "공연 제목", example = "레미제라블")
    private String title;

    @Schema(description = "공연 장소", example = "블루스퀘어 마스터카드홀")
    private String venueName;

    @Schema(description = "공연 시작일 — 순수 첫공연 날짜. 예매 가능 시점(ticketOpenDate)과는 별개 값이다",
            example = "2024-07-01T19:00:00")
    private LocalDateTime startDate;

    @Schema(description = "공연 종료일 — 입력 필드 아님. enableDates(회차) 중 가장 마지막 날짜로 서버가 자동 계산한다",
            example = "2024-08-31T21:00:00")
    private LocalDateTime endDate;

    @Schema(description = "관람 연령 제한", example = "8")
    private Integer ageLimit;

    @Schema(description = "포스터 이미지 URL", example = "https://cdn.example.com/poster.jpg")
    private String posterUrl;

    @Schema(description = "장르 목록", example = "[\"MUSICAL\"]")
    private List<GenreType> genres;

    @Schema(description = "KOPIS 연동 공연 여부. true면 KOPIS 연동 공연, false면 크리에이터가 직접 등록한 공연", example = "false")
    private Boolean isKopis;

    @Schema(description = "로그인한 회원의 즐겨찾기 여부 (비로그인이면 항상 false)", example = "false")
    private boolean isFavorite;

    // task.md 7-5 — 오픈예정 여부(조회 시각이 예매 가능 일자 이전인지). 목록은 캐시를 거치지 않고
    // 매번 Performance 엔티티로부터 조립되므로(AdvancePerformanceRepository), from()에서 바로
    // 현재 시각 기준으로 계산해도 staleness 문제가 없다.
    @Schema(description = "오픈예정 여부 (조회 시각이 예매 가능 일자 이전이면 true)", example = "false")
    private boolean isUpcoming;

    @Builder
    public PerformanceListDto(Long id, String title, String venueName, LocalDateTime startDate,
                              LocalDateTime endDate, Integer ageLimit, String posterUrl, List<GenreType> genres,
                              Boolean isKopis, boolean isFavorite, boolean isUpcoming) {
        this.id = id;
        this.title = title;
        this.venueName = venueName;
        this.startDate = startDate;
        this.endDate = endDate;
        this.ageLimit = ageLimit;
        this.posterUrl = posterUrl;
        this.genres = genres;
        this.isKopis = isKopis;
        this.isFavorite = isFavorite;
        this.isUpcoming = isUpcoming;
    }

    public static PerformanceListDto from(Performance performance, boolean isFavorite) {
        return of(performance.getId(), performance.getTitle(), performance.getVenue_name(),
                performance.getStart_date(), performance.getEnd_date(), performance.getAgeLimit(),
                performance.getPosterUrl(), CollectedGenrePolicy.visibleGenres(performance),
                performance.isKopisLinked(), isFavorite, performance.getTicketOpenDate());
    }

    /** 엔티티 없이 컬럼 값으로 만든다 — 공개 목록·임박 목록은 필요한 컬럼만 조회해 이 경로로 조립한다. */
    public static PerformanceListDto of(Long id, String title, String venueName, LocalDateTime startDate,
                                        LocalDateTime endDate, Integer ageLimit, String posterUrl,
                                        List<GenreType> genres, boolean isKopis, boolean isFavorite,
                                        LocalDateTime ticketOpenDate) {
        return PerformanceListDto.builder()
                .id(id)
                .title(title)
                .venueName(venueName)
                .startDate(startDate)
                .endDate(endDate)
                .ageLimit(ageLimit)
                .posterUrl(posterUrl)
                .genres(genres)
                .isKopis(isKopis)
                .isFavorite(isFavorite)
                .isUpcoming(ticketOpenDate != null && LocalDateTime.now().isBefore(ticketOpenDate))
                .build();
    }

    public static PerformanceListDto from(Performance performance) {
        return from(performance, false);
    }
}

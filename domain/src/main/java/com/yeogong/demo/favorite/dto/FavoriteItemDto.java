package com.yeogong.demo.favorite.dto;

import com.yeogong.demo.favorite.PerformanceType;

import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "즐겨찾기 목록 항목 — 국내/해외 공연을 공통 형태로 담는다")
public class FavoriteItemDto {

    @Schema(description = "즐겨찾기 ID (다음 페이지 cursor 값)", example = "42")
    private Long favoriteId;

    @Schema(description = "대상 종류")
    private PerformanceType performanceType;

    @Schema(description = "대상 ID (PERFORMANCE=Performance.id, OVERSEA=해외 공연 묶음 id — 해외 목록 응답의 id와 같은 값)", example = "1")
    private Long refId;

    @Schema(description = "제목/공연명")
    private String title;

    @Schema(description = "포스터/이미지 URL")
    private String posterUrl;

    // subInfo(국내: 공연장명 / 해외: 도시)와 venueName(해외: 공연장명)으로 나뉘어 있던 걸 하나로
    // 통합했다 — 해외 공연도 이제 실제 공연장명을 저장하므로(task.md 5-1), 굳이 도시로 대체 표시할
    // 이유가 없어졌다. 국내/해외 모두 이 필드 하나가 카드의 "공연장명" 줄이다.
    @Schema(description = "공연장명 (국내/해외 공통)")
    private String venueName;

    @Schema(description = "시작일")
    private LocalDateTime startDate;

    // task.md 5-2 — 관심목록(국내) 시안의 "수요일 20:00" 강조 칩. 지난 회차는 제외한 가장 가까운
    // 회차 시작 일시. 예정 회차가 없으면(전부 지났거나 아직 등록 전) null.
    @Schema(description = "가장 가까운 회차 시작 일시 (국내만; 해외는 항상 null)")
    private LocalDateTime nextSessionDate;

    // task.md 5-2 — 시안의 "무료공연" 분류 칩용 장르/무료 여부. 필터로 거를 수 있는 값(genre)은
    // 응답에도 실어주는 게 자연스럽다는 방침에 따라 국내 항목에만 채운다.
    @Schema(description = "장르 목록 (국내만; 해외는 항상 빈 리스트)")
    private List<GenreType> genres;

    @Schema(description = "무료 공연 여부 (국내만; 해외는 항상 false)")
    private boolean isFree;

    @Schema(description = "국가 태그 (해외만; 국내는 항상 null)", example = "US")
    private CountryTag countryTag;

    @Schema(description = "티켓 구매 링크 (해외만; 국내는 항상 null)")
    private String url;

    @Builder
    public FavoriteItemDto(Long favoriteId, PerformanceType performanceType, Long refId,
                            String title, String posterUrl, String venueName, LocalDateTime startDate,
                            LocalDateTime nextSessionDate, List<GenreType> genres, boolean isFree,
                            CountryTag countryTag, String url) {
        this.favoriteId = favoriteId;
        this.performanceType = performanceType;
        this.refId = refId;
        this.title = title;
        this.posterUrl = posterUrl;
        this.venueName = venueName;
        this.startDate = startDate;
        this.nextSessionDate = nextSessionDate;
        this.genres = genres != null ? genres : Collections.emptyList();
        this.isFree = isFree;
        this.countryTag = countryTag;
        this.url = url;
    }

    public static FavoriteItemDto from(Long favoriteId, Performance p, LocalDateTime nextSessionDate) {
        return FavoriteItemDto.builder()
                .favoriteId(favoriteId)
                .performanceType(PerformanceType.PERFORMANCE)
                .refId(p.getId())
                .title(p.getTitle())
                .posterUrl(p.getPosterUrl())
                .venueName(p.getVenue_name())
                .startDate(p.getStart_date())
                .nextSessionDate(nextSessionDate)
                .genres(CollectedGenrePolicy.visibleGenres(p))
                .isFree(p.getPrice() == null || p.getPrice() == 0L)
                .build();
    }

    public static FavoriteItemDto from(Long favoriteId, OverseaPerformanceGroup o) {
        return FavoriteItemDto.builder()
                .favoriteId(favoriteId)
                .performanceType(PerformanceType.OVERSEA)
                .refId(o.getId())
                .title(o.getName())
                .posterUrl(o.getImageUrl())
                .venueName(o.getVenueName())
                .startDate(o.getStartDate() != null ? o.getStartDate().atStartOfDay() : null)
                .countryTag(o.getCountryTag())
                .url(o.getUrl())
                .build();
    }
}

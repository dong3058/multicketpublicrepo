package com.yeogong.demo.performance.overseas.dto;

import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
@Schema(description = "해외 공연 목록 항목 — 같은 공연·같은 공연장의 여러 회차를 카드 하나로 묶은 단위")
public class OverseaPerformanceListDto {

    @Schema(description = "커서·즐겨찾기용 내부 ID (공연 묶음 ID)", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;

    @Schema(description = "대표 회차(오늘 이후 가장 가까운 회차)의 Ticketmaster ID", example = "vvG1wzkg9rJq0")
    private String ticketmasterId;

    @Schema(description = "공연명", example = "Radiohead Live")
    private String name;

    @Schema(description = "공연장명", example = "Madison Square Garden")
    private String venueName;

    @Schema(description = "도시", example = "New York")
    private String city;

    @Schema(description = "국가", example = "United States Of America")
    private String country;

    @Schema(description = "국가명(한글)", example = "미국")
    private String countryKoreanName;

    // task.md 5-1 — 상세 화면 없이 목록 카드에서 바로 국가 칩("영국(GB)")을 그리기 위해 필요.
    // 쿼리 파라미터로는 이미 받고 있던 필터 값을 응답에도 함께 실어준다.
    @Schema(description = "국가 태그 필터용 값 (US/GB/EU/ETC)", example = "GB")
    private CountryTag countryTag;

    @Schema(description = "공연 시작일 — 오늘 이후 가장 가까운 회차(url과 같은 회차)의 날짜, 모두 지났으면 가장 최근 회차 날짜")
    private LocalDate startDate;

    // 회차마다 마지막 날(종료일, 없으면 시작일) 중 가장 늦은 날이라 단일 날짜 공연은 시작일과 같다.
    @Schema(description = "공연 종료일 — 묶음의 마지막 회차 날짜. 단일 날짜 공연이면 시작일과 같음")
    private LocalDate endDate;

    // task.md 4번 — 상세 동기화 전에는 비어있을 수 있어, 그 경우 null로 채운다.
    @Schema(description = "예매 시작일시 (KST) — 공연 날짜와 별개로, 티켓 구매가 가능한 기간의 시작. 상세 동기화 전이면 null")
    private LocalDateTime salesStartDate;

    @Schema(description = "예매 종료일시 (KST) — 이 시각이 지나면 더 이상 예매할 수 없다. 상세 동기화 전이면 null")
    private LocalDateTime salesEndDate;

    @Schema(description = "장르 ID", example = "KnvZfZ7v7l1")
    private String genreId;

    @Schema(description = "이미지 URL")
    private String imageUrl;

    // task.md 5-1 — 해외 공연은 상세 화면을 두지 않기로 하면서, 목록 카드에서 바로 티켓마스터로
    // 나갈 수 있어야 해서 상세 DTO에만 있던 값을 목록에도 내려준다.
    @Schema(description = "티켓 링크 — 오늘 이후 가장 가까운 회차의 예매 페이지 (상세 화면 없이 카드에서 바로 이동)")
    private String url;

    @Schema(description = "로그인한 회원의 즐겨찾기 여부 (비로그인이면 항상 false)", example = "false")
    private boolean isFavorite;

    @Builder
    public OverseaPerformanceListDto(Long id, String ticketmasterId, String name, String venueName, String city,
                                      String country, String countryKoreanName, CountryTag countryTag,
                                      LocalDate startDate, LocalDate endDate,
                                      LocalDateTime salesStartDate, LocalDateTime salesEndDate,
                                      String genreId, String imageUrl, String url,
                                      boolean isFavorite) {
        this.id = id;
        this.ticketmasterId = ticketmasterId;
        this.name = name;
        this.venueName = venueName;
        this.city = city;
        this.country = country;
        this.countryKoreanName = countryKoreanName;
        this.countryTag = countryTag;
        this.startDate = startDate;
        this.endDate = endDate;
        this.salesStartDate = salesStartDate;
        this.salesEndDate = salesEndDate;
        this.genreId = genreId;
        this.imageUrl = imageUrl;
        this.url = url;
        this.isFavorite = isFavorite;
    }

    public static OverseaPerformanceListDto from(OverseaPerformanceGroup p, boolean isFavorite) {
        return OverseaPerformanceListDto.builder()
                .id(p.getId())
                .ticketmasterId(p.getTicketmasterId())
                .name(p.getName())
                .venueName(p.getVenueName())
                .city(p.getCity())
                .country(p.getCountry() != null ? p.getCountry().getCountryName() : null)
                .countryKoreanName(p.getCountry() != null ? p.getCountry().getKoreanName() : null)
                .countryTag(p.getCountryTag())
                .startDate(p.getStartDate())
                .endDate(p.getEndDate())
                .salesStartDate(p.getSalesStartDate())
                .salesEndDate(p.getSalesEndDate())
                .genreId(p.getGenreId())
                .imageUrl(p.getImageUrl())
                .url(p.getUrl())
                .isFavorite(isFavorite)
                .build();
    }

    public static OverseaPerformanceListDto from(OverseaPerformanceGroup p) {
        return from(p, false);
    }
}

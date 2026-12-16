package com.yeogong.demo.performance.dto.reponse;

import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.ticket.dto.DiscountDto;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.ticket.dto.SeasonTabDto;
import java.util.List;
import java.util.Map;

// toBuilder=true: L1 캐시(PerformanceDetailCacheService)에는 isFavorite=false로 조립된 값이 저장되고,
// 캐시 히트 이후 호출부가 로그인 회원 기준 실제 isFavorite만 덮어써 새 인스턴스를 만들 때 사용한다.
@Builder(toBuilder = true)
@Getter
@Schema(description = "공연 상세 응답")
public class PerformanceDetail {

    @Schema(description = "KOPIS 연동 공연 여부. true면 KOPIS 연동 공연, false면 크리에이터가 직접 등록한 공연", example = "false")
    private Boolean isKopis;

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

    @Schema(description = "공연 런타임", example = "2시간 40분 (인터미션 20분 포함)")
    private String runTime;

    @Schema(description = "관람 연령 제한", example = "8")
    private Integer ageLimit;

    @Schema(description = "티켓 가격 (원)", example = "130000")
    private Long price;

    @Schema(description = "포스터 이미지 URL", example = "https://cdn.example.com/poster.jpg")
    private String posterUrl;

    @Schema(description = "상세페이지 이미지 URL 목록 (최대 5장)")
    private List<String> detailImageUrls;

    @Schema(description = "공연 시놉시스")
    private String synopsis;

    // v1은 1.0.0 베이스라인 계약을 유지한다 — area/region 통일(#138)은 v2에서만 적용된다
    // (PerformanceDetailV2, api-versioning 스킬 참고).
    @Schema(description = "지역 (시/도 단위)")
    private Area area;

    @Schema(description = "장르 목록", example = "[\"MUSICAL\"]")
    private List<GenreType> genres;

    @Schema(description = "오픈런 여부", example = "false")
    private Boolean isOpenRun;

    @Schema(description = "대학로 공연 여부 (장르에 DAEHAKRO가 있으면 true)", example = "false")
    private Boolean isDaeHakRo;

    @Schema(description = "외부 예매처 링크 목록(노출 순서). KOPIS 공연은 공공(.go.kr/.or.kr) → 무료 플랫폼 → 나머지(KOPIS 순서) 순이고, "
            + "창작자 공연은 비어 있거나 1개", example = "[\"https://ticket.example.com\"]")
    private List<String> ticketLinks;

    @Schema(description = "예매 마감 시간 (분 단위). 공연 시작 N분 전까지만 예매 가능. null이면 제한 없음", example = "30")
    private Integer limitTime;

    @Schema(description = "문의 안내 (전화번호·운영 시간·카카오톡 채널 등 자유 텍스트)")
    private String inquiryContent;

    @Schema(description = "주최/기획", example = "(주)공연기획사")
    private String organizer;

    @Schema(description = "예매/관람 유의사항")
    private String precautions;

    @Schema(description = "인당 최대 예매수. null이면 제한 없음", example = "4")
    private Integer maxReservationPerPerson;

    @Schema(description = "출연진·스태프 목록")
    private List<CrewInfoDto> crewInfos;

    @Schema(description = "공연 날짜 및 잔여 좌석 목록")
    private List<TicketDateDto> ticketDates;

    @Schema(description = "적용 가능한 할인 목록")
    private List<DiscountDto> discounts;

    @Schema(description = "로그인한 회원의 즐겨찾기 여부 (비로그인이면 항상 false)", example = "false")
    private boolean isFavorite;

    // task.md 7-5 — ticketOpenDate는 캐시 가능한 정적 값이라 from()에서 채우지만, isUpcoming은
    // "현재 시각"에 의존하는 파생값이라 이 L1 캐시(PerformanceDetailCacheService)에는 절대 들어가지
    // 않는다 — isFavorite과 동일하게 캐시 히트 이후 PerformanceService.getPerformanceDetail()가
    // 매 요청마다 재계산해 toBuilder()로 덮어쓴다(그렇지 않으면 캐시 TTL 동안 "예매 가능 시각이
    // 지남"이 반영되지 않는 staleness가 생긴다).
    @Schema(description = "예매 가능 일자", example = "2024-05-01T10:00:00")
    private LocalDateTime ticketOpenDate;

    @Schema(description = "오픈예정 여부 (조회 시각이 예매 가능 일자 이전이면 true)", example = "false")
    private boolean isUpcoming;

    // 시즌 목록·선택 시즌은 조회마다 달라지는 값이라 isFavorite처럼 캐시 밖에서 채운다(PerformanceService).
    @Schema(description = "회차·가격·할인·기간의 기준이 된 시즌 ID. 시즌이 없는 공연(KOPIS)은 null")
    private Long selectedSeasonId;

    @Schema(description = "시즌 선택 목록(최근 시즌 → 지난 시즌)")
    private List<SeasonTabDto> seasons;

    // L1 캐시에 담긴 값이 어느 활성 시즌 기준인지 — 응답에는 내보내지 않고, PerformanceService가 실제 활성 시즌과
    // 비교해 다르면 캐시를 다시 채우는 데만 쓴다.
    @JsonIgnore
    private Long cachedCurrentSeasonId;

    // 시즌 목록과 시즌별 최저가 — 공연 정보·할인과 같은 기준(최대 10분 지연 허용, 공연 수정 시 MQ로 무효화)으로 L1 캐시에
    // 함께 담아, 상세 조회마다 시즌·티켓 종류를 다시 읽지 않는다(k6 혼합 부하: 시즌 도입 뒤 상세 SQL이 1번 → 3번).
    // 응답에는 내보내지 않는다 — 응답의 seasons·price는 PerformanceService가 이 값으로 매 요청 계산한다.
    // 시즌 엔티티는 날짜·번호 같은 값만 읽고 연관(공연)은 건드리지 않는다.
    @JsonIgnore
    @Builder.Default
    private List<PerformanceSeason> cachedSeasons = List.of();

    @JsonIgnore
    @Builder.Default
    private Map<Long, Long> cachedSeasonMinPrices = Map.of();

    public static PerformanceDetail from(Performance performance, List<TicketDateDto> ticketDates,
                                         List<DiscountDto> discounts, boolean isFavorite) {
        return PerformanceDetail.builder()
                .isKopis(performance.isKopisLinked())
                .title(performance.getTitle())
                .venueName(performance.getVenue_name())
                .startDate(performance.getStart_date())
                .endDate(performance.getEnd_date())
                .ticketOpenDate(performance.getTicketOpenDate())
                .runTime(performance.getRunTime())
                .ageLimit(performance.getAgeLimit())
                .price(performance.getPrice())
                .posterUrl(performance.getPosterUrl())
                .detailImageUrls(List.of(performance.getDetailImageUrls()))
                .synopsis(performance.getSynopsis())
                .area(performance.getArea())
                .genres(CollectedGenrePolicy.visibleGenres(performance))
                .isOpenRun(performance.getIsOpenRun())
                .isDaeHakRo(performance.isDaeHakRo())
                .ticketLinks(performance.getTicketLinks())
                .limitTime(performance.getLimitTime())
                .inquiryContent(performance.getInquiryContent())
                .organizer(performance.getOrganizer())
                .precautions(performance.getPrecautions())
                .maxReservationPerPerson(performance.getMaxReservationPerPerson())
                .crewInfos(CrewInfoDto.listFrom(performance.getCrewInfos()))
                .ticketDates(ticketDates)
                .discounts(discounts != null ? discounts : List.of())
                .isFavorite(isFavorite)
                .cachedCurrentSeasonId(performance.getCurrentSeasonId())
                .build();
    }

    public static PerformanceDetail from(Performance performance, List<TicketDateDto> ticketDates,
                                         List<DiscountDto> discounts) {
        return from(performance, ticketDates, discounts, false);
    }

    public static PerformanceDetail from(Performance performance, List<TicketDateDto> ticketDates) {
        return from(performance, ticketDates, List.of(), false);
    }

    public static PerformanceDetail from(Performance performance) {
        return from(performance, List.of(), List.of(), false);
    }
}

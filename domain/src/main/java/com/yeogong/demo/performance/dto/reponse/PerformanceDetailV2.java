package com.yeogong.demo.performance.dto.reponse;

import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.ticket.dto.DiscountDto;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

// v1 PerformanceDetail과 내용은 같고 지역 필드만 area 대신 region을 쓴다(#138, api-versioning 스킬 참고).
// L1 캐시(PerformanceDetailCacheService)는 PerformanceDetail 전용이라 이 클래스는 캐시를 타지 않는다
// (PerformanceV2Controller가 매 요청마다 라이브로 조립한다) — toBuilder가 필요 없다.
@Builder
@Getter
@Schema(description = "공연 상세 응답 (v2 — 지역 필드가 region)")
public class PerformanceDetailV2 {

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

    // Area(KOPIS 원본 시/도 코드 보존용)는 Performance 엔티티 내부에서만 쓰고 응답으로는 노출하지
    // 않는다 — 광주/전남처럼 Area와 1:1이 아닌 경우가 있어 클라이언트는 항상 Region 기준으로
    // 다뤄야 한다(Member.region과도 동일 체계). Performance.applyArea()가 area 설정 시 region도
    // 함께 채우므로 별도 변환 없이 그대로 노출하면 된다.
    @Schema(description = "지역 (시/도 단위). 대학로 공연은 지역이 아니라 장르(isDaeHakRo/genres의 DAEHAKRO)로 구분하며 " +
            "지역값은 SEOUL. GWANGJU_JEONNAM은 광주광역시+전라남도 통합값")
    private Region region;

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

    @Schema(description = "예매 가능 일자", example = "2024-05-01T10:00:00")
    private LocalDateTime ticketOpenDate;

    @Schema(description = "오픈예정 여부 (조회 시각이 예매 가능 일자 이전이면 true)", example = "false")
    private boolean isUpcoming;

    public static PerformanceDetailV2 from(Performance performance, List<TicketDateDto> ticketDates,
                                            List<DiscountDto> discounts, boolean isFavorite, boolean isUpcoming) {
        return PerformanceDetailV2.builder()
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
                .region(performance.getRegion())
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
                .isUpcoming(isUpcoming)
                .build();
    }
}

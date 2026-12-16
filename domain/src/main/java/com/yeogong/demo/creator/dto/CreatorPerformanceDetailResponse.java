package com.yeogong.demo.creator.dto;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.reponse.CrewInfoDto;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetail;
import com.yeogong.demo.ticket.dto.DiscountDto;
import com.yeogong.demo.ticket.dto.TicketAccountResponse;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.ticket.dto.TicketInfoDto;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Builder
@Schema(description = "크리에이터 공연 상세 응답")
public class CreatorPerformanceDetailResponse {

    @Schema(description = "공연 ID", example = "1")
    private Long performanceId;

    @Schema(description = "공연 제목", example = "레미제라블")
    private String title;

    @Schema(description = "공연 장소", example = "블루스퀘어 마스터카드홀")
    private String venueName;

    @Schema(description = "공연 시작일", example = "2024-07-01T19:00:00")
    private LocalDateTime startDate;

    @Schema(description = "공연 종료일", example = "2024-08-31T21:00:00")
    private LocalDateTime endDate;

    @Schema(description = "공연 런타임", example = "2시간 40분 (인터미션 20분 포함)")
    private String runTime;

    @Schema(description = "관람 연령 제한", example = "8")
    private Integer ageLimit;

    @Schema(description = "티켓 가격 (원)", example = "130000")
    private Long price;

    @Schema(description = "포스터 이미지 URL", example = "https://cdn.example.com/poster.jpg")
    private String posterUrl;

    @Schema(description = "공연 시놉시스")
    private String synopsis;

    // v1은 1.0.0 베이스라인 계약을 유지한다 — area/region 통일(#138)은 v2에서만 적용된다
    // (CreatorPerformanceDetailResponseV2, api-versioning 스킬 참고).
    @Schema(description = "지역 (시/도 단위)")
    private Area area;

    @Schema(description = "장르 목록", example = "[\"MUSICAL\"]")
    private List<GenreType> genres;

    @Schema(description = "오픈런 여부", example = "false")
    private Boolean isOpenRun;

    @Schema(description = "대학로 공연 여부 (장르에 DAEHAKRO가 있으면 true)", example = "false")
    private Boolean isDaeHakRo;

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

    @Schema(description = "KOPIS 연동 공연 여부. true면 KOPIS 연동 공연, false면 크리에이터가 직접 등록한 공연", example = "false")
    private Boolean isKopis;

    @Schema(description = "등록 일시", example = "2024-01-01T00:00:00")
    private LocalDateTime createDate;

    @Schema(description = "수정 일시", example = "2024-06-01T12:00:00")
    private LocalDateTime updateDate;

    @Schema(description = "출연진·스태프 목록")
    private List<CrewInfoDto> crewInfos;

    @Schema(description = "총 좌석 수", example = "500")
    private Long amount;

    @Schema(description = "회차 목록 — 조회한 시즌(seasonId, 생략 시 대표 시즌)의 회차. id는 수정 API ticketDates diff에 쓴다")
    private List<TicketDateDto> ticketDates;

    @Schema(description = "티켓 유형 목록")
    private List<TicketInfoDto> ticketInfos;

    @Schema(description = "적용 가능한 할인 목록")
    private List<DiscountDto> discounts;

    @Schema(description = "(오픈런 전용) 현재 시각 기준 공연 전체(모든 시즌)에서 가장 나중에 예정된 회차 일시.",
            example = "2025-08-20T19:00:00", nullable = true)
    private LocalDateTime lastScheduledTicketDate;

    @Schema(description = "KOPIS 예매 데이터 전송 여부", example = "false")
    private Boolean kopisSendEnabled;

    @Schema(description = "극작가·원작자 (KOPIS 전송용, 미입력이면 null)", nullable = true)
    private String prfOriginator;

    @Schema(description = "우리 플랫폼 단독판매 여부 (KOPIS 전송용, 미입력이면 null)", nullable = true)
    private Boolean singleSale;

    @Schema(description = "수상실적 (KOPIS 전송용, 미입력이면 null)", nullable = true)
    private String awards;

    public static CreatorPerformanceDetailResponse of(Long performanceId,
                                                      Performance performance,
                                                      PerformanceDetail detail,
                                                      TicketAccountResponse ticketAccount,
                                                      List<TicketDateDto> ticketDates,
                                                      LocalDateTime createDate,
                                                      LocalDateTime updateDate,
                                                      LocalDateTime lastScheduledTicketDate) {
        return CreatorPerformanceDetailResponse.builder()
                .performanceId(performanceId)
                .title(detail.getTitle())
                .venueName(detail.getVenueName())
                .startDate(detail.getStartDate())
                .endDate(detail.getEndDate())
                .runTime(detail.getRunTime())
                .ageLimit(detail.getAgeLimit())
                .price(detail.getPrice())
                .posterUrl(detail.getPosterUrl())
                .synopsis(detail.getSynopsis())
                .area(detail.getArea())
                .genres(detail.getGenres())
                .isOpenRun(detail.getIsOpenRun())
                .isDaeHakRo(detail.getIsDaeHakRo())
                .limitTime(detail.getLimitTime())
                .inquiryContent(detail.getInquiryContent())
                .organizer(detail.getOrganizer())
                .precautions(detail.getPrecautions())
                .maxReservationPerPerson(detail.getMaxReservationPerPerson())
                .isKopis(detail.getIsKopis())
                .crewInfos(detail.getCrewInfos())
                .createDate(createDate)
                .updateDate(updateDate)
                .amount(ticketAccount.getAmount())
                .ticketDates(ticketDates)
                .ticketInfos(ticketAccount.getTicketInfos() == null
                        ? List.of() : ticketAccount.getTicketInfos())
                .discounts(ticketAccount.getDiscounts() == null
                        ? List.of() : ticketAccount.getDiscounts())
                .lastScheduledTicketDate(lastScheduledTicketDate)
                // 공개 상세(PerformanceDetail, L1 캐시)에는 넣지 않는다 — 창작자 수정 화면에서만 필요한 값이다.
                .kopisSendEnabled(performance.isKopisSendEnabled())
                .prfOriginator(performance.getPrfOriginator())
                .singleSale(performance.getSingleSale())
                .awards(performance.getAwards())
                .build();
    }
}

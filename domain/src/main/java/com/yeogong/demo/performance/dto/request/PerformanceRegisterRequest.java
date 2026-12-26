package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.Genre;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

// @Builder(+@AllArgsConstructor)는 JSON 디시리얼라이즈(@NoArgsConstructor + 필드 바인딩)와 무관하게,
// CreatorService.registerV2()가 PerformanceRegisterRequestV2(지역이 region)를 이 v1 모양
// (지역이 area)으로 변환할 때만 쓴다.
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Schema(description = "공연 등록 요청")
public class PerformanceRegisterRequest {

    @Schema(description = "공연 제목", example = "레미제라블")
    @NotBlank
    private String title;

    @Schema(description = "공연 장소명", example = "예술의전당 오페라극장")
    @NotBlank
    private String venueName;

    @Schema(description = "하위 호환을 위해 받지만 쓰지 않는다 — 시작일·종료일은 회차(enableDates)로 서버가 정한다",
            example = "2025-06-01T14:00:00")
    private LocalDateTime startDate;

    @Schema(description = "예매 가능 일자(오픈예정 판별 기준 — 조회 시각이 이 값 이전이면 오픈예정, 이 시각 전에는 예매 불가). " +
            "현재 시각 이후이면서 첫 회차(enableDates 최솟값)보다 반드시 이전이어야 합니다(같아도 위반, 400)",
            example = "2025-05-01T10:00:00")
    @NotNull
    private LocalDateTime ticketOpenDate;

    @Schema(description = "장르 목록 (복수 선택 가능, 최대 5개). 클래식/국악/대중음악/무용/서커스·마술/복합·실험창작극(EXPERIMENTAL)과 무료(FREE)는 선택할 수 없으며 보내면 400. FREE는 티켓 최저가가 0원이면 서버가 자동으로 붙인다", example = "[\"MUSICAL\", \"PLAY\"]")
    @NotNull
    private List<GenreType> genres;

    // v1은 1.0.0 베이스라인 계약을 유지한다 — area/region 통일(#138)은 v2에서만 적용된다
    // (PerformanceRegisterRequestV2, api-versioning 스킬 참고).
    @NotNull
    @Schema(description = "지역 (시/도 단위)")
    private Area area;

    @NotNull
    @Schema(description = "오픈런 여부. 오픈런이면 등록 후 수정 API로 다음 시즌을 이어 붙일 수 있다", example = "false")
    private Boolean isOpenRun;

    @Schema(description = "공연 런타임", example = "2시간 50분 (인터미션 20분 포함)")
    @NotNull
    private String runTime;

    @Schema(description = "관람 연령 제한", example = "7")
    @NotNull
    @PositiveOrZero
    private Integer ageLimit;

    @Schema(description = "공연 시놉시스")
    private String synopsis;

    @Schema(description = "외부 티켓 링크", example = "https://ticket.example.com/12345")
    private String ticketLink;

    @Schema(description = "총 좌석 수", example = "300")
    @NotNull
    @PositiveOrZero
    private Long amount;

    @Schema(description = "포스터 이미지 CDN URL", example = "https://cdn.example.com/img/performance_poster/uuid.jpg")
    private String posterImageUrl;

    @Schema(description = "상세페이지 이미지 CDN URL 목록 (최대 5장). 필수 아님",
            example = "[\"https://cdn.example.com/img/performance_detail_image/uuid.jpg\"]")
    private List<String> detailImageUrls;

    @Schema(description = "크루(출연진·스태프) 목록")
    private List<CrewInfoRequest> crewInfos;

    @Schema(description = "공연 회차 일시 목록(첫 시즌 회차). 오픈런 여부와 관계없이 필수, 최소 1개 이상, 모두 현재 이후. " +
            "완전히 같은 일시가 두 번 있으면 400(같은 날 다른 시각은 허용). " +
            "공연 시작일·종료일은 별도 입력 없이 이 목록의 가장 이른·늦은 날짜로 서버가 정한다")
    private List<LocalDateTime> enableDates;

    @Valid
    @Schema(description = "하위 호환을 위해 받지만 쓰지 않는다 — 회차는 enableDates로 보낸다")
    private List<OpenRunScheduleRequest> schedules;

    @Valid
    @Schema(description = "티켓 유형별 가격 정보 목록. ticketType은 공연당 하나씩만 가능하며 중복이면 400.")
    private List<TicketInfoRequest> ticketInfos;

    @PositiveOrZero
    @Schema(description = "예매 마감 시간 (분 단위). 공연 시작 N분 전까지만 예매 가능. null이면 제한 없음", example = "30")
    private Integer limitTime;

    @Schema(description = "할인 목록 (최대 9개). null이면 할인 없음")
    private List<DiscountRequest> discounts;

    @NotBlank
    @Schema(description = "문의 안내 (전화번호·운영 시간·카카오톡 채널 등 자유 텍스트)",
            example = "02-1234-5678 (평일 10:00~18:00, 점심시간 12:00~13:00 제외)\n카카오톡 채널: @yeogong")
    private String inquiryContent;

    @Schema(description = "주최/기획", example = "(주)공연기획사")
    private String organizer;

    @Schema(description = "예매/관람 유의사항", example = "공연 시작 후에는 입장이 제한될 수 있습니다.")
    private String precautions;

    @NotNull
    @Min(1)
    @Builder.Default
    @Schema(description = "인당 최대 예매수. 최소 1(필수). 필드를 빼면 1, null을 보내면 400", example = "4")
    private Integer maxReservationPerPerson = 1;

    @Schema(description = "KOPIS(공연예술통합전산망)로 예매 데이터 전송 여부. true면 이 공연의 인앱 결제 " +
            "티켓(0원 포함)이 매일 KOPIS로 전송된다. null이면 false", example = "false")
    private Boolean kopisSendEnabled;

    @Size(max = 500)
    @Schema(description = "극작가·원작자. kopisSendEnabled=true일 때만 사용(선택). 비우면 \"극작가 없음\"으로 전송",
            example = "빅토르 위고")
    private String prfOriginator;

    @Schema(description = "우리 플랫폼 단독판매 여부(KOPIS 필수 Y/N). kopisSendEnabled=true일 때만 사용. 비우면 N(false)으로 저장·전송. " +
            "내한공연 여부는 입력 없이 항상 N으로 전송된다",
            example = "false")
    private Boolean singleSale;

    @Size(max = 500)
    @Schema(description = "수상실적(회차명+수상명). kopisSendEnabled=true일 때만 사용(선택). 비우면 \"수상실적 없음\"으로 전송",
            example = "제5회 한국뮤지컬어워즈 작품상")
    private String awards;
}

package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.genre.GenreUpdateRequest;
import jakarta.validation.Valid;
import com.yeogong.demo.performance.dto.Region;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "공연 수정 요청. 메타데이터 필드는 따로 설명이 없으면 변동이 없어도 기존값을 채워 보낸다. " +
        "시즌 값(seasonId·ticketOpenDate·amount·ticketDates·ticketInfos·discounts)은 null이면 변경 없음이고, 목록은 바뀌는 " +
        "항목만 담는 diff 방식이다(각 필드 설명 참고)")
public class PerformanceUpdateRequestV2 implements PerformanceMetadataUpdate {

    @Schema(description = "수정할 공연 ID", example = "1")
    @NotNull
    private Long performanceId;

    @Schema(description = "공연 제목 변동이 없는 케이스에도 그대로 제목을 넣어주세요", example = "레미제라블")
    @NotBlank
    private String title;

    @Schema(description = "공연 장소명 없는 케이스에도 그대로 장소명을 넣어주세요", example = "예술의전당 오페라극장")
    @NotBlank
    private String venueName;

    @Schema(description = "수정할 시즌 id(상세 응답 ticketAccount.seasons[].seasonId). 있으면 그 시즌을 고치고(예매가 열린 " +
            "시즌이면 400), 없으면서 티켓 값(amount·ticketDates·ticketInfos·discounts)을 보내면 마지막 시즌 뒤에 새 시즌을 만든다" +
            "(오픈런만). 둘 다 없으면 시즌은 그대로 두고 메타데이터만 고친다", example = "12")
    private Long seasonId;

    @Schema(description = "대상 시즌(seasonId) 또는 새로 만들 시즌의 예매 가능 일자. null이면 변경 없음. 시즌 첫 회차 " +
            "이전이어야 하고, 새 시즌을 만들 때는 필수", example = "2025-05-01T10:00:00")
    private LocalDateTime ticketOpenDate;

    @Schema(description = "장르 변경 (추가/삭제 목록). null이면 장르 변경 없음")
    private GenreUpdateRequest genreUpdate;

    @Schema(description = "지역 (시/도 단위). 변경사항이 없다면 기존값을 그대로 넣어주세요. " +
            "대학로 공연이면 지역은 SEOUL, 장르에 DAEHAKRO를 넣는다. " +
            "GWANGJU_JEONNAM은 광주광역시+전라남도 통합값")
    @NotNull
    private Region region;

    @Schema(description = "오픈런 여부. 언제든 바꿀 수 있다. 오픈런만 seasonId 없이 티켓 값을 보내 새 시즌을 만들 수 있다",
            example = "false")
    @NotNull
    private Boolean isOpenRun;

    @Schema(description = "공연 런타임", example = "2시간 50분 (인터미션 20분 포함)")
    @NotNull
    private String runTime;

    @Schema(description = "관람 연령 제한", example = "7")
    @NotNull
    private Integer ageLimit;

    @Schema(description = "공연 시놉시스")
    private String synopsis;

    @Schema(description = "포스터 이미지 변경 여부 (true면 posterImageUrl 필수)", example = "false")
    @NotNull
    private boolean posterChanged;

    @Schema(description = "포스터 이미지 CDN URL (posterChanged=true일 때만 사용)",
            example = "https://cdn.example.com/img/performance_poster/uuid.jpg")
    private String posterImageUrl;

    @Schema(description = "상세페이지 이미지 변경 (추가/삭제 목록, 최대 5장). null이면 변경 없음")
    private DetailImageUpdateRequest detailImageUpdate;

    @Schema(description = "회차당 총 좌석 수. null이면 변경 없음. seasonId 시즌에 반영(이미 예매된 매수보다 적게는 못 줄임)하거나, " +
            "새 시즌을 만들 때는 그 시즌 값(null이면 이전 시즌 값 승계)", example = "300")
    private Long amount;

    @Valid
    @Schema(description = "회차 diff 목록 — 추가(ticketDateId 없음)·일시 변경(ticketDateId+enableDate)·삭제(deleted=true)할 " +
            "회차만 담는다. null이면 변경 없음. 삭제는 실제 삭제. 시즌 시작일·종료일은 남은 회차로 서버가 " +
            "다시 계산한다. seasonId 없이 보내면 id 없이 담은 회차들로 새 시즌을 만든다(이전 시즌 마지막 회차 이후만)")
    private List<TicketDateUpdateRequest> ticketDates;

    @Schema(description = "크루(출연진·스태프) 수정 목록 -- " +
            "삭제 or 수정 or 새로이 추가 되는 케이스에만 포함시키면 됩니다")
    private List<CrewUpdateRequest> crews;

    @Valid
    @Schema(description = "티켓 종류 diff 목록 — 추가(ticketInfoId 없음)·변경·삭제(deleted=true)할 항목만 담는다. null이면 " +
            "변경 없음. 새 시즌을 만들 때는 id 없이 담은 항목이 새 시즌 티켓 종류가 된다(null이면 이전 시즌 승계)")
    private List<TicketInfoUpdateRequest> ticketInfos;

    @Schema(description = "예매 마감 시간 (분 단위). 공연 시작 N분 전까지만 예매 가능. null이면 제한 없음", example = "30")
    private Integer limitTime;

    @Valid
    @Schema(description = "할인 diff 목록 — 추가(discountId 없음)·변경·삭제(deleted=true)할 항목만 담는다. null이면 변경 없음. " +
            "반영 후 남은 할인이 최대 5개, 값은 시즌 최저가 기준으로 검증된다. 새 시즌을 만들 때는 id 없이 담은 항목이 새 시즌 " +
            "할인이 된다(null이면 이전 시즌 승계)")
    private List<DiscountUpdateRequest> discounts;

    @Schema(description = "문의 안내 (전화번호·운영 시간·카카오톡 채널 등 자유 텍스트). null이면 기존값 유지",
            example = "02-1234-5678 (평일 10:00~18:00, 점심시간 12:00~13:00 제외)\n카카오톡 채널: @yeogong")
    private String inquiryContent;

    @Schema(description = "주최/기획. null이면 기존값 유지", example = "(주)공연기획사")
    private String organizer;

    @Schema(description = "예매/관람 유의사항. null이면 기존값 유지", example = "공연 시작 후에는 입장이 제한될 수 있습니다.")
    private String precautions;

    @Schema(description = "인당 최대 예매수. null이면 기존값 유지, 0이면 제한 없음으로 해제", example = "4")
    private Integer maxReservationPerPerson;

    @Schema(description = "KOPIS 예매 데이터 전송 여부. null이면 아래 3개 필드까지 전부 변경 없음. 값을 보내면 " +
            "아래 3개 필드도 같이 교체된다(null로 보낸 필드는 비워짐). false면 3개 필드는 무시되고 비워진다. " +
            "일반(비오픈런) 공연은 공연 시작 이후 기존값과 달라지면 요청이 거부된다", example = "true")
    private Boolean kopisSendEnabled;

    @Size(max = 500)
    @Schema(description = "극작가·원작자. kopisSendEnabled=true일 때만 사용(선택). 비우면 \"극작가 없음\"으로 전송",
            example = "빅토르 위고")
    private String prfOriginator;

    @Schema(description = "우리 플랫폼 단독판매 여부. kopisSendEnabled=true일 때만 사용(선택). 비우면 N으로 전송",
            example = "false")
    private Boolean singleSale;

    @Size(max = 500)
    @Schema(description = "수상실적(회차명+수상명). kopisSendEnabled=true일 때만 사용(선택). 비우면 \"수상실적 없음\"으로 전송",
            example = "제5회 한국뮤지컬어워즈 작품상")
    private String awards;
}

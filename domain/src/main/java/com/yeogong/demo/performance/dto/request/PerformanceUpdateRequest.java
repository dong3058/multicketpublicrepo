package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.genre.GenreUpdateRequest;
import com.yeogong.demo.performance.dto.Region;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "공연 수정 요청(v1) 따로 description의 설명이된게 아니라면 " +
        "변동이 없는 값들은 기존값을 채워 넣어주시면됩니다. 티켓 값(amount·enableDates·ticketInfos·discounts·" +
        "ticketOpenDate)은 대표 시즌에 반영된다 — 대표 시즌 현재 값과 같으면 변경 없음, 다르면 대표 시즌을 보낸 목록으로 " +
        "통째로 교체하며 대표 시즌 예매가 이미 열렸으면 400. 시즌 지정·다음 시즌 추가는 PUT /api/v2/creator/update")
public class PerformanceUpdateRequest implements PerformanceMetadataUpdate {

    @Schema(description = "수정할 공연 ID", example = "1")
    @NotNull
    private Long performanceId;

    @Schema(description = "공연 제목 변동이 없는 케이스에도 그대로 제목을 넣어주세요", example = "레미제라블")
    @NotBlank
    private String title;

    @Schema(description = "공연 장소명 없는 케이스에도 그대로 장소명을 넣어주세요", example = "예술의전당 오페라극장")
    @NotBlank
    private String venueName;

    @Schema(description = "공연 시작일. 하위 호환을 위해 받지만 쓰지 않는다 — 시작일·종료일은 회차(enableDates)로 " +
            "서버가 정한다. 기존값을 넣어주세요", example = "2025-06-01T14:00:00")
    @NotNull
    private LocalDateTime startDate;

    @Schema(description = "대표 시즌의 예매 가능 일자. 변동없는 케이스에는 기존값을 넣어주세요. 현재 시각 이후이면서 " +
            "대표 시즌 첫 회차보다 반드시 이전이어야 합니다(같아도 위반, 400). " +
            "대표 시즌 예매가 이미 열렸으면(저장된 값이 지났으면) 이 값과 회차·수량·티켓·할인을 바꿀 수 없습니다",
            example = "2025-05-01T10:00:00")
    @NotNull
    private LocalDateTime ticketOpenDate;

    @Schema(description = "장르 변경 (추가/삭제 목록). null이면 장르 변경 없음")
    private GenreUpdateRequest genreUpdate;

    @Schema(description = "지역 (시/도 단위). 변경사항이 없다면 기존값을 그대로 넣어주세요. " +
            "대학로 공연이면 지역은 SEOUL, 장르에 DAEHAKRO를 넣는다. " +
            "GWANGJU_JEONNAM은 광주광역시+전라남도 통합값")
    @NotNull
    private Region region;

    @Schema(description = "오픈런 여부. 언제든 바꿀 수 있고 회차에는 영향이 없다(회차는 enableDates로만 정한다)",
            example = "false")
    @NotNull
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

    @Schema(description = "포스터 이미지 변경 여부 (true면 posterImageUrl 필수)", example = "false")
    @NotNull
    private boolean posterChanged;

    @Schema(description = "포스터 이미지 CDN URL (posterChanged=true일 때만 사용)",
            example = "https://cdn.example.com/img/performance_poster/uuid.jpg")
    private String posterImageUrl;

    @Schema(description = "상세페이지 이미지 변경 (추가/삭제 목록, 최대 5장). null이면 변경 없음")
    private DetailImageUpdateRequest detailImageUpdate;

    @Schema(description = "회차당 총 좌석 수(대표 시즌). null이면 변경 없음, 바꾸면 기존 회차 잔여석도 같은 차이만큼 함께 조정",
            example = "300")
    @PositiveOrZero
    private Long amount;

    @Schema(description = "대표 시즌의 공연 가능 날짜·시간 목록(일반·오픈런 공통). null이면 변경 없음, " +
            "전달 시 기존 회차 전체 교체(같은 일시는 유지)이며 최소 1개 이상이어야 함. 완전히 같은 일시가 두 번 있으면 " +
            "400(같은 날 다른 시각은 허용). 이전·다음 시즌 회차와 겹치면 400")
    private List<LocalDateTime> enableDates;

    @Valid
    @Schema(description = "하위 호환을 위해 받지만 쓰지 않는다 — 회차는 enableDates로 보낸다")
    private List<OpenRunScheduleRequest> schedules;

    @Schema(description = "크루(출연진·스태프) 수정 목록 -- " +
            "삭제 or 수정 or 새로이 추가 되는 케이스에만 포함시키면 됩니다")
    private List<CrewUpdateRequest> crews;

    @Valid
    @Schema(description = "대표 시즌의 티켓 유형별 가격 목록. null이면 변경 없음. 전달 시 기존 전체 교체. " +
            "ticketType은 공연당 하나씩만 가능하며 중복이면 400.")
    private List<TicketInfoRequest> ticketInfos;

    @PositiveOrZero
    @Schema(description = "예매 마감 시간 (분 단위). 회차 시작 N분 전까지만 예매 가능. null이면 기존값 유지, 0이면 회차 시작 시각까지 예매 가능", example = "30")
    private Integer limitTime;

    @Schema(description = "대표 시즌의 할인 목록. null이면 변경 없음. 전달 시 기존 전체 교체.")
    private List<DiscountRequest> discounts;

    @Schema(description = "문의 안내 (전화번호·운영 시간·카카오톡 채널 등 자유 텍스트). null 또는 빈 문자열이면 기존값 유지(등록 필수 항목이라 비울 수 없음)",
            example = "02-1234-5678 (평일 10:00~18:00, 점심시간 12:00~13:00 제외)\n카카오톡 채널: @yeogong")
    private String inquiryContent;

    @Schema(description = "주최/기획. null이면 기존값 유지, 빈 문자열(\"\")이면 비움", example = "(주)공연기획사")
    private String organizer;

    @Schema(description = "예매/관람 유의사항. null이면 기존값 유지, 빈 문자열(\"\")이면 비움", example = "공연 시작 후에는 입장이 제한될 수 있습니다.")
    private String precautions;

    @Min(1)
    @Schema(description = "인당 최대 예매수. null이면 기존값 유지, 1 이상만 가능(0·음수는 400)", example = "4")
    private Integer maxReservationPerPerson;

    @Schema(description = "하위 호환을 위해 받지만 쓰지 않는다 — 티켓 값은 대표 시즌에 바로 반영되고, 다음 시즌 " +
            "추가는 PUT /api/v2/creator/update로 한다",
            example = "2025-09-01T00:00:00")
    private LocalDateTime openRunEffectiveFrom;

    @Schema(description = "KOPIS 예매 데이터 전송 여부. null이면 아래 3개 필드까지 전부 변경 없음. 값을 보내면 " +
            "아래 3개 필드도 같이 교체된다(null로 보낸 필드는 비워짐). false면 3개 필드는 무시되고 비워진다. " +
            "일반(비오픈런) 공연은 예매 오픈(저장된 ticketOpenDate) 이후 전송 여부와 3개 필드가 기존값과 달라지면 " +
            "요청이 거부된다. 오픈런은 판매 이력(결제 확정 주문)이 생기면 전송 여부를 바꿀 수 없다", example = "true")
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

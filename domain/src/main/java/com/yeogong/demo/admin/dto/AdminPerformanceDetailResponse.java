package com.yeogong.demo.admin.dto;

import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.reponse.CrewInfoDto;
import com.yeogong.demo.ticket.dto.DiscountDto;
import com.yeogong.demo.ticket.dto.TicketDateDto;
import com.yeogong.demo.ticket.dto.TicketInfoDto;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Builder
@Schema(description = "관리자 공연 상세 응답")
public class AdminPerformanceDetailResponse {

    @Schema(description = "공연 ID", example = "1")
    private Long performanceId;

    @Schema(description = "KOPIS 공연 ID", example = "PF220846")
    private String kopisId;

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
    // (AdminPerformanceDetailResponseV2, api-versioning 스킬 참고).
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

    @Schema(description = "삭제 여부", example = "false")
    private Boolean deleted;

    @Schema(description = "KOPIS 동기화 일시", example = "2024-06-01T03:00:00")
    private LocalDateTime syncedAt;

    @Schema(description = "등록 일시", example = "2024-01-01T00:00:00")
    private LocalDateTime createDate;

    @Schema(description = "수정 일시", example = "2024-06-01T12:00:00")
    private LocalDateTime updateDate;

    @Schema(description = "출연진·스태프 목록")
    private List<CrewInfoDto> crewInfos;

    @Schema(description = "총 좌석 수", example = "500")
    private Long amount;

    @Schema(description = "잔여 좌석 수", example = "123")
    private Long amountLeft;

    @Schema(description = "공연 날짜 목록")
    private List<TicketDateDto> ticketDates;

    @Schema(description = "티켓 유형 목록")
    private List<TicketInfoDto> ticketInfos;

    @Schema(description = "적용 가능한 할인 목록")
    private List<DiscountDto> discounts;

    @Schema(description = "크리에이터 회원 ID", example = "5")
    private Long memberId;

    @Schema(description = "크리에이터 닉네임. 탈퇴로 회원 정보가 삭제된 경우 \"탈퇴한 회원\"", example = "작가님")
    private String memberNickname;

    @Schema(description = "크리에이터 이메일. 탈퇴로 회원 정보가 삭제된 경우 null", example = "creator@example.com")
    private String memberEmail;

    @Schema(description = "크리에이터 회원 유형. 탈퇴로 회원 정보가 삭제된 경우 null")
    private MemberType memberType;

    @Schema(description = "크리에이터 회원 상태. 탈퇴로 회원 정보가 삭제된 경우 null")
    private MemberStatus memberStatus;

    public static AdminPerformanceDetailResponse of(Performance performance,
                                                    com.yeogong.demo.ticket.dto.TicketAccountResponse ticketAccount,
                                                    List<TicketDateDto> ticketDates,
                                                    Long amount) {
        // member_id는 있는데 member row가 없으면(탈퇴로 하드 삭제) resolved가 비어 있다 — id는 그대로 두고
        // 닉네임만 기본값으로 채운다. KOPIS 공연처럼 애초에 창작자가 없으면 둘 다 null.
        Member member = performance.getMember();
        Member resolved = MemberFallback.resolve(member).orElse(null);

        return AdminPerformanceDetailResponse.builder()
                .performanceId(performance.getId())
                .kopisId(performance.getKopisId())
                .title(performance.getTitle())
                .venueName(performance.getVenue_name())
                .startDate(performance.getStart_date())
                .endDate(performance.getEnd_date())
                .runTime(performance.getRunTime())
                .ageLimit(performance.getAgeLimit())
                .price(performance.getPrice())
                .posterUrl(performance.getPosterUrl())
                .synopsis(performance.getSynopsis())
                .area(performance.getArea())
                .genres(performance.getGenreAssociations().stream()
                        .map(ga -> ga.getGenre().getGenreType())
                        .toList())
                .isOpenRun(performance.getIsOpenRun())
                .isDaeHakRo(performance.isDaeHakRo())
                .ticketLinks(performance.getTicketLinks())
                .limitTime(performance.getLimitTime())
                .deleted(performance.isDeleted())
                .syncedAt(performance.getSyncedAt())
                .createDate(performance.getCreateDate())
                .updateDate(performance.getUpdateDate())
                .crewInfos(CrewInfoDto.listFrom(performance.getCrewInfos()))
                .amount(amount)
                .ticketDates(ticketDates)
                .ticketInfos(ticketAccount.getTicketInfos() != null
                        ? ticketAccount.getTicketInfos() : List.of())
                .discounts(ticketAccount.getDiscounts() != null
                        ? ticketAccount.getDiscounts() : List.of())
                .memberId(member != null ? member.getId() : null)
                .memberNickname(member != null ? MemberFallback.nickName(member) : null)
                .memberEmail(resolved != null ? resolved.getEmail() : null)
                .memberType(resolved != null ? resolved.getMemberType() : null)
                .memberStatus(resolved != null ? resolved.getMemberStatus() : null)
                .build();
    }
}

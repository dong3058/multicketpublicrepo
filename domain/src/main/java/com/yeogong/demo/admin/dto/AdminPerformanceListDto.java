package com.yeogong.demo.admin.dto;

import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.Performance;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "관리자 공연 목록 항목")
public class AdminPerformanceListDto {

    @Schema(description = "공연 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;

    @Schema(description = "공연 제목", example = "레미제라블")
    private String title;

    @Schema(description = "공연 장소", example = "블루스퀘어 마스터카드홀")
    private String venueName;

    @Schema(description = "공연 시작일", example = "2024-07-01T19:00:00")
    private LocalDateTime startDate;

    @Schema(description = "공연 종료일", example = "2024-08-31T21:00:00")
    private LocalDateTime endDate;

    @Schema(description = "장르 목록", example = "[\"MUSICAL\"]")
    private List<GenreType> genres;

    @Schema(description = "삭제 여부", example = "false")
    private Boolean deleted;

    @Schema(description = "크리에이터 회원 ID", example = "5")
    private Long memberId;

    @Schema(description = "크리에이터 닉네임. 탈퇴로 회원 정보가 삭제된 경우 \"탈퇴한 회원\"", example = "작가님")
    private String memberNickname;

    public static AdminPerformanceListDto from(Performance performance) {
        return new AdminPerformanceListDto(
                performance.getId(),
                performance.getTitle(),
                performance.getVenue_name(),
                performance.getStart_date(),
                performance.getEnd_date(),
                performance.getGenreAssociations().stream()
                        .map(ga -> ga.getGenre().getGenreType())
                        .toList(),
                performance.isDeleted(),
                performance.getMember() != null ? performance.getMember().getId() : null,
                performance.getMember() != null ? MemberFallback.nickName(performance.getMember()) : null
        );
    }

    private AdminPerformanceListDto(Long id, String title, String venueName,
                                    LocalDateTime startDate, LocalDateTime endDate,
                                    List<GenreType> genres, Boolean deleted,
                                    Long memberId, String memberNickname) {
        this.id = id;
        this.title = title;
        this.venueName = venueName;
        this.startDate = startDate;
        this.endDate = endDate;
        this.genres = genres;
        this.deleted = deleted;
        this.memberId = memberId;
        this.memberNickname = memberNickname;
    }
}

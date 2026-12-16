package com.yeogong.demo.performance.dto.reponse;

import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.dto.CastStaff;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.util.Comparator;
import java.util.List;

@Getter
@Builder
@Schema(description = "출연진·스태프 정보")
public class CrewInfoDto {

    @Schema(description = "출연진 ID", example = "1")
    private Long crewId;

    @Schema(description = "이름", example = "홍길동")
    private String name;

    @Schema(description = "프로필 이미지 URL", example = "https://cdn.example.com/crew.jpg")
    private String imgUrl;

    @Schema(description = "배우인지 스태프인지 (CAST / STAFF). 화면에 노출할지는 client가 판단한다.")
    private CastStaff castStaff;

    // task.md 5번 — cast/staff와 별개로 client가 화면에 노출할 자유 텍스트 역할명.
    @Schema(description = "화면에 노출할 역할명 (예: 주연, 연출, 음악감독). null일 수 있다.", example = "주연")
    private String role;

    public static CrewInfoDto from(CrewInfo crewInfo) {
        return CrewInfoDto.builder()
                .crewId(crewInfo.getId())
                .name(crewInfo.getName())
                .imgUrl(crewInfo.getProfileImage())
                .castStaff(crewInfo.getCastStaff())
                .role(crewInfo.getRole())
                .build();
    }

    /**
     * task.md 6번 — 창작자가 입력한 순서를 보존해 반환한다. cast 그룹 전체가 staff 그룹보다 먼저
     * 노출되고, 각 그룹 안에서는 {@link CrewInfo#getOrderIndex()} 오름차순(=입력 순서)이다.
     */
    public static List<CrewInfoDto> listFrom(List<CrewInfo> crewInfos) {
        return sortForDisplay(crewInfos).stream()
                .map(CrewInfoDto::from)
                .toList();
    }

    /** cast 그룹 전체가 staff 그룹보다 먼저 오도록, 각 그룹 안에서는 orderIndex 오름차순으로 정렬한다. */
    public static List<CrewInfo> sortForDisplay(List<CrewInfo> crewInfos) {
        return crewInfos.stream()
                .sorted(Comparator.comparing((CrewInfo c) -> c.getCastStaff() == CastStaff.STAFF)
                        .thenComparingInt(CrewInfo::getOrderIndex))
                .toList();
    }
}

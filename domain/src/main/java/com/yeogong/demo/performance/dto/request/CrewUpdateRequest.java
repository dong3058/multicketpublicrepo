package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.performance.dto.CastStaff;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class CrewUpdateRequest {

    @Schema(description = "정보가 수정되는 crew의 id값 " +
            "만약 새로이 추가하는 사람이면 비워둔채로 제공하고 수정 및 삭제시에는 채워줘야합니다.")
    private Long crewId;
    @Schema(description = "수정하는 name값, 변경사항이 없다면 기존값을")
    @NotBlank
    private String name;
    @Schema(description = "수정하는 castStaff값 변경사항이없다면 기존값을. DB 기록·정렬 기준으로만 " +
            "쓰이고 client 응답에는 노출되지 않는다 — 화면 표시용 역할명은 role을 사용한다.")
    @NotNull
    private CastStaff castStaff;
    @Schema(description = "화면에 노출할 자유 텍스트 역할명(예: 주연, 연출, 음악감독). " +
            "응답의 cast/staff 자리를 이 값이 대신한다. null이면 응답에서 생략된다.", example = "주연")
    private String role;
    @Schema(description = "이미지 교체시에는 true입니다")
    @NotNull
    private boolean imageChanged;
    @Schema(description = "이미지 교체시 필수값으로 들어가야합니다")
    private String profileImageUrl;
    @Schema(description = "삭제여부 표시 삭제시에는 true 아니면 false")
    @NotNull
    private boolean deleted;
}

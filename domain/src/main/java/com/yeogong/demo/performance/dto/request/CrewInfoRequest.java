package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.performance.dto.CastStaff;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class CrewInfoRequest {

    @Schema(description = "출연자 이름")
    @NotBlank
    private String name;
    @NotNull
    @Schema(description = "배우 인지 혹은 스태프인지 (CAST / STAFF). DB 기록·정렬 기준으로만 쓰이고 " +
            "client 응답에는 노출되지 않는다 — 화면 표시용 역할명은 role을 사용한다.", example = "CAST")
    private CastStaff castStaff;
    @Schema(description = "화면에 노출할 자유 텍스트 역할명(예: 주연, 연출, 음악감독). " +
            "응답의 cast/staff 자리를 이 값이 대신한다. null이면 응답에서 생략된다.", example = "주연")
    private String role;
    @Schema(description = "프로필 url cdn주소가 들어갑니다")
    private String profileImageUrl;
}

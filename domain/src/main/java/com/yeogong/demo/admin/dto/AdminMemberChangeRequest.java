package com.yeogong.demo.admin.dto;

import com.yeogong.demo.member.domain.MemberEvent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "회원 상태 변경 요청")
public class AdminMemberChangeRequest {

    @Schema(description = "변경할 회원 ID", example = "1")
    @NotNull
    private Long memberId;

    @Schema(description = "적용할 상태 전이 이벤트 (APPROVE / FREEZE / UNFREEZE / BAN). " +
            "현재 회원 상태에서 허용되지 않는 이벤트면 400으로 거부된다.")
    @NotNull
    private MemberEvent event;
}

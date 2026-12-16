package com.yeogong.demo.admin.dto;

import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "관리자 회원 목록 조회 응답")
public class AdminMemberListResponse {

    @Schema(description = "회원 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<AdminMemberListDto> data;

    @Schema(description = "다음 페이지 존재 여부", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Boolean hasNext;

    // task.md 1번 — AdminMemberListRequest의 선택 필터를 응답에도 그대로 되돌려준다.
    @Schema(description = "적용된 회원 유형 필터")
    private final MemberType appliedMemberType;

    @Schema(description = "적용된 회원 상태 필터")
    private final MemberStatus appliedMemberStatus;

    @Schema(description = "적용된 검색 키워드")
    private final String appliedKeyword;

    public AdminMemberListResponse(List<AdminMemberListDto> data, Boolean hasNext) {
        this(data, hasNext, null, null, null);
    }

    public AdminMemberListResponse(List<AdminMemberListDto> data, Boolean hasNext,
                                    MemberType appliedMemberType, MemberStatus appliedMemberStatus,
                                    String appliedKeyword) {
        this.data = data;
        this.hasNext = hasNext;
        this.appliedMemberType = appliedMemberType;
        this.appliedMemberStatus = appliedMemberStatus;
        this.appliedKeyword = appliedKeyword;
    }
}

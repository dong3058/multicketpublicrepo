package com.yeogong.demo.admin.dto;

import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Schema(description = "관리자 회원 목록 조회 요청")
public class AdminMemberListRequest {

    @Schema(description = "커서 ID (첫 페이지는 0)", example = "0")
    private Long cursorId = 0L;

    @Schema(description = "회원 유형 필터 (CREATOR / MASTER / USER)")
    private MemberType memberType;

    @Schema(description = "회원 상태 필터 (COMPLETE / FROZEN / PENDING)")
    private MemberStatus memberStatus;

    @Schema(description = "검색 키워드 (닉네임·이메일 부분 일치)", example = "홍길동")
    private String keyword;
}

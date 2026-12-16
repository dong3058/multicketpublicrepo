package com.yeogong.demo.admin.dto;

import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
@Schema(description = "관리자 회원 목록 항목")
public class AdminMemberListDto {

    @Schema(description = "회원 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private Long id;

    @Schema(description = "닉네임", example = "홍길동")
    private String nickName;

    @Schema(description = "이메일", example = "hong@example.com")
    private String email;

    @Schema(description = "회원 유형 (AUDIENCE / CREATOR / MASTER)")
    private MemberType memberType;

    @Schema(description = "회원 상태 (COMPLETE / FROZEN / PENDING)")
    private MemberStatus memberStatus;

    @Schema(description = "로그인 유형 (LOCAL / KAKAO / GOOGLE)")
    private LoginType loginType;

    @Schema(description = "휴대폰 번호 (마스킹 없이 그대로 제공)", example = "010-1234-5678")
    private String phoneNumber;

    @Schema(description = "탈퇴 처리 중 여부 — 탈퇴 직후 회원 정보가 완전히 삭제되기 전까지만 true", example = "false")
    private Boolean deleted;

    @Schema(description = "가입 일시", example = "2024-01-15T10:00:00")
    private LocalDateTime createDate;

    @Schema(description = "마지막 로그인 일시", example = "2024-06-01T09:30:00")
    private LocalDateTime lastLoginAt;

    public AdminMemberListDto(Long id, String nickName, String email,
                              MemberType memberType, MemberStatus memberStatus,
                              LoginType loginType, String phoneNumber,
                              LocalDateTime createDate, LocalDateTime lastLoginAt) {
        this.id = id;
        this.nickName = nickName;
        this.email = email;
        this.memberType = memberType;
        this.memberStatus = memberStatus;
        this.loginType = loginType;
        this.phoneNumber = phoneNumber;
        this.deleted = memberStatus == MemberStatus.DELETED;
        this.createDate = createDate;
        this.lastLoginAt = lastLoginAt;
    }
}

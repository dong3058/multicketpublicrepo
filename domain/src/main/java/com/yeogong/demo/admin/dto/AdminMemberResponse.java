package com.yeogong.demo.admin.dto;

import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.dto.Region;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Schema(description = "관리자 회원 상세 응답")
public class AdminMemberResponse {

    @Schema(description = "회원 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;

    @Schema(description = "닉네임", example = "홍길동")
    private final String nickName;

    @Schema(description = "이메일", example = "hong@example.com")
    private final String email;

    @Schema(description = "프로필 이미지 URL", example = "https://cdn.example.com/profile.jpg")
    private final String profileUrl;

    @Schema(description = "성별 (MALE / FEMALE)")
    private final Gender gender;

    @Schema(description = "로그인 유형 (LOCAL / KAKAO / GOOGLE)")
    private final LoginType loginType;

    @Schema(description = "회원 유형 (AUDIENCE / CREATOR / MASTER)")
    private final MemberType memberType;

    @Schema(description = "회원 상태 (COMPLETE / FROZEN / PENDING)")
    private final MemberStatus memberStatus;

    @Schema(description = "생년 (연도)", example = "1995")
    private final Integer year;

    @Schema(description = "생월", example = "8")
    private final Integer month;

    @Schema(description = "생일", example = "15")
    private final Integer day;

    @Schema(description = "탈퇴 처리 중 여부 — 탈퇴 직후 회원 정보가 완전히 삭제되기 전까지만 true", example = "false")
    private final Boolean deleted;

    @Schema(description = "마지막 로그인 일시", example = "2024-06-01T09:30:00")
    private final LocalDateTime lastLoginAt;

    @Schema(description = "가입 일시", example = "2024-01-15T10:00:00")
    private final LocalDateTime createDate;

    @Schema(description = "수정 일시", example = "2024-06-01T12:00:00")
    private final LocalDateTime updateDate;

    @Schema(description = "선호 장르 목록", example = "[\"MUSICAL\"]")
    private final List<GenreType> genres;

    @Schema(description = "선호 지역")
    private final Region region;

    @Schema(description = "휴대폰 번호", example = "010-1234-5678")
    private final String phoneNumber;

    public AdminMemberResponse(Member member) {
        this.id = member.getId();
        this.nickName = member.getNickName();
        this.email = member.getEmail();
        this.profileUrl = member.getProfileUrl();
        this.gender = member.getGender();
        this.loginType = member.getLoginType();
        this.memberType = member.getMemberType();
        this.memberStatus = member.getMemberStatus();
        this.year = member.getYear();
        this.month = member.getMonth();
        this.day = member.getDay();
        this.deleted = member.isDeleted();
        this.lastLoginAt = member.getLastLoginAt();
        this.createDate = member.getCreateDate();
        this.updateDate = member.getUpdateDate();
        this.genres = member.getGenreAssociations().stream()
                .map(ga -> ga.getGenre().getGenreType())
                .toList();
        this.region = member.getRegion();
        this.phoneNumber = member.getPhoneNumber();
    }
}

package com.yeogong.demo.member.dto;

import com.yeogong.demo.consent.dto.ConsentHistoryItem;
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
@Schema(description = "회원 정보 응답")
public class MemberResponse {

    @Schema(description = "닉네임", example = "홍길동")
    private final String nickName;

    @Schema(description = "이메일", example = "hong@example.com")
    private final String email;

    @Schema(description = "프로필 이미지 URL", example = "https://cdn.example.com/profile.jpg")
    private final String profileUrl;

    @Schema(description = "성별 (MALE / FEMALE / NONE)")
    private final Gender gender;

    @Schema(description = "로그인 유형 (LOCAL / KAKAO / GOOGLE / NAVER)")
    private final LoginType loginType;

    @Schema(description = "회원 유형 (AUDIENCE / CREATOR / MASTER)")
    private final MemberType memberType;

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

    @Schema(description = "회원 상태 (COMPLETE / FROZEN / PENDING)")
    private MemberStatus memberStatus;

    @Schema(description = "선호 장르 목록", example = "[\"MUSICAL\", \"PLAY\"]")
    private final List<GenreType> genres;

    @Schema(description = "선호 지역")
    private final Region region;

    @Schema(description = "이름 — 창작자/관리자는 본인인증 실명, 관객은 직접 입력값(PATCH /api/member/me, 검증되지 않은 자기신고 값). 미입력이면 null", example = "홍길동")
    private final String name;

    @Schema(description = "휴대폰 번호 — 관객 직접 입력값은 하이픈 없는 숫자만(10~11자리). 본인인증 값은 PortOne 응답 형식 그대로. 미입력이면 null", example = "01012345678")
    private final String phoneNumber;

    @Schema(description = "본인인증(개인) 완료 여부 — 값은 유지되지만 관객은 false여도 428 게이트를 받지 않는다(창작자/관리자만 적용)", example = "true")
    private final Boolean authCheck;

    @Schema(description = "creator 계좌/파트너 인증(BusinessAuth) 완료 여부 — authCheck와는 별개 플래그", example = "false")
    private final Boolean businessAuthCompleted;

    @Schema(description = "주문 관련 알림(FCM 푸시) 수신 동의 여부", example = "true")
    private final Boolean orderNotificationEnabled;

    @Schema(description = "이메일 알림 수신 동의 여부", example = "true")
    private final Boolean emailNotificationEnabled;

    @Schema(description = "이벤트·혜택 푸시 수신 동의 여부 — 현재는 저장·조회만 되고 실제 발송 경로는 " +
            "없다", example = "true")
    private final Boolean eventBenefitPushEnabled;

    // task.md 추가 지시(2차) 4번 — 자기 자신의 데이터 조회 시(GET /api/member/me) 약관 타입별 현재
    // 동의 상태를 함께 내려준다. 회원가입/정보수정/이메일변경 등 "조회"가 아닌 응답에서는 별도 조회
    // 비용을 들이지 않도록 빈 리스트로 둔다(MemberService.readMeService()에서만 실제 값을 채움).
    @Schema(description = "약관 타입별 현재 동의 상태 (GET /api/member/me 에서만 채워짐, 그 외 " +
            "응답에서는 항상 빈 배열)")
    private final List<ConsentHistoryItem> consents;

    // task.md 1번 — 자기 자신의 데이터 조회 시(GET /api/member/me)에만 실제 값을 채운다(consents와
    // 동일한 이유). 삭제된 공연은 제외한 개수이며, creator가 아닌 회원은 항상 0이다.
    @Schema(description = "creator가 등록한 공연 갯수(삭제된 공연 제외, GET /api/member/me 에서만 " +
            "채워짐, 그 외 응답에서는 항상 0)", example = "3")
    private final long registeredPerformanceCount;

    public MemberResponse(Member member) {
        this(member, List.of());
    }

    public MemberResponse(Member member, List<ConsentHistoryItem> consents) {
        this(member, consents, 0L);
    }

    public MemberResponse(Member member, List<ConsentHistoryItem> consents, long registeredPerformanceCount) {
        this.nickName = member.getNickName();
        this.email = member.getEmail();
        this.profileUrl = member.getProfileUrl();
        this.gender = member.getGender();
        this.loginType = member.getLoginType();
        this.memberType = member.getMemberType();
        this.year = member.getYear();
        this.month = member.getMonth();
        this.day = member.getDay();
        this.deleted = member.isDeleted();
        this.lastLoginAt = member.getLastLoginAt();
        this.createDate = member.getCreateDate();
        this.updateDate = member.getUpdateDate();
        this.memberStatus = member.getMemberStatus();
        this.genres = member.getGenreAssociations().stream()
                .map(ga -> ga.getGenre().getGenreType())
                .toList();
        this.region = member.getRegion();
        this.name = member.getName();
        this.phoneNumber = member.getPhoneNumber();
        this.authCheck = member.getAuthCheck();
        this.businessAuthCompleted = member.getBusinessAuthCompleted();
        this.orderNotificationEnabled = member.getOrderNotificationEnabled();
        this.emailNotificationEnabled = member.getEmailNotificationEnabled();
        this.eventBenefitPushEnabled = member.getEventBenefitPushEnabled();
        this.consents = consents != null ? consents : List.of();
        this.registeredPerformanceCount = registeredPerformanceCount;
    }
}

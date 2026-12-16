package com.yeogong.demo.member.dto;

import com.yeogong.demo.genre.GenreUpdateRequest;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.performance.dto.Region;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Schema(description = "회원 정보 수정 요청. null 로 전달된 필드는 기존 값을 유지합니다(단 nickName은 필수). " +
        "name/phoneNumber는 관객(AUDIENCE) 전용 직접 입력 필드입니다.")
public class MemberUpdateRequest {

    @NotBlank
    @Schema(description = "닉네임입니다. 변동 사항이없는 케이스에도 기존 닉네임을 보내주세요", example = "새닉네임")
    private String nickName;

    @Size(max = 50)
    @Schema(description = "관객 직접 입력 이름(본인인증 없이 이용 시). null이면 변경하지 않음. 관객만 가능", example = "홍길동")
    private String name;

    @Pattern(regexp = "^01[016789]\\d{7,8}$", message = "휴대폰 번호는 하이픈 없이 숫자만 입력해주세요")
    @Schema(description = "관객 직접 입력 휴대폰 번호(하이픈 없이 숫자만, 10~11자리). null이면 변경하지 않음. 관객만 가능",
            example = "01012345678")
    private String phoneNumber;

    @Schema(description = "성별 (MALE / FEMALE / NONE, null 이면 변경하지 않음)")
    private Gender gender;

    @Schema(description = "프로필 이미지 CDN URL", example = "https://cdn.example.com/img/member_profile/uuid.jpg")
    private String profileImageUrl;

    @Schema(description = "관심 장르 변경 (추가/삭제 목록). null이면 장르 변경 없음")
    private GenreUpdateRequest genreUpdate;

    @Schema(description = "선호 지역")
    private Region region;

    @Schema(description = "주문 관련 알림(FCM 푸시) 수신 동의 여부. null이면 변경하지 않음", example = "true")
    private Boolean orderNotificationEnabled;

    @Schema(description = "이메일 알림 수신 동의 여부. null이면 변경하지 않음", example = "true")
    private Boolean emailNotificationEnabled;

    @Schema(description = "이벤트·혜택 푸시 수신 동의 여부. null이면 변경하지 않음", example = "true")
    private Boolean eventBenefitPushEnabled;
}

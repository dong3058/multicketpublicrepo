package com.yeogong.demo.member.dto;

import com.yeogong.demo.consent.dto.ConsentItemRequest;
import com.yeogong.demo.member.domain.*;
import com.yeogong.demo.member.domain.entity.Member;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
@Schema(description = "회원가입 요청")
public class MemberCreateRequest {

    @NotBlank
    @Email
    @Schema(description = "이메일 (이메일 형식 필수)", example = "user@example.com")
    private String email;

    @NotBlank
    @Size(min = 2, max = 20)
    @Schema(description = "닉네임 (2~20자)", example = "홍길동")
    private String nickName;

    @NotBlank
    @Size(min = 8)
    @Schema(description = "비밀번호 (8자 이상)", example = "password123!")
    private String password;

    // task.md 7-1 — consents는 선택이다. 보내지 않으면(null/빈 배열) 동의 없이 가입되고, 이후
    // 로그인한 뒤 POST /api/member/consent로 남긴다(OAuth2 회원과 같은 흐름). 다만 보낸 경우에는
    // 서비스 이용약관/개인정보처리방침/만 14세 이상 확인이 전부 agreed=true여야 하며, 하나라도
    // agreed=false이거나 목록에 빠져 있으면 가입이 거부된다(MemberConsentService.saveSignupConsents 참고). 마케팅 정보 수신동의는 선택이다.
    // OAuth2 회원은 이 요청 자체를 거치지 않으므로(SocialAuthService.login이 첫 로그인 시 자동 가입)
    // 항상 로그인 이후 별도 API로 동의를 남긴다.
    // 각 항목은 GET /consent-document로 미리 조회한 현재 문서의 id(documentId)를 가리킨다
    // (task.md 추가 지시 3번 — type은 그 문서로부터 서버가 파생시키므로 요청 필드에 없음).
    @Valid
    @Schema(description = "약관 동의 목록 (선택 — 생략하면 가입 후 POST /api/member/consent로 남긴다. " +
            "보낸 경우 SERVICE_TERMS/PRIVACY_POLICY/AGE_OVER_14 타입 문서가 전부 agreed=true여야 하며, false이거나 빠지면 400)")
    private List<ConsentItemRequest> consents;

    public Member toEntity(String encodedPassword, MemberStatus memberStatus, EmailWhiteList emailWhiteList) {
        return Member.builder()
                .email(email)
                .nickName(nickName)
                .password(encodedPassword)
                .memberType(MemberType.CREATOR)
                .loginType(LoginType.LOCAL)
                .memberStatus(memberStatus)
                .emailWhiteList(emailWhiteList)
                .gender(Gender.NONE)
                .build();
    }

}

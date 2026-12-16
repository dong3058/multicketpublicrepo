package com.yeogong.demo.member.dto;

import com.yeogong.demo.member.domain.AuthPurpose;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 본인인증 진행 요청 — {@link com.yeogong.demo.member.service.MemberService#checkAuth}가 처리한다.
 * creator를 포함한 모든 회원 유형이 동일하게 이 요청으로 개인 본인인증을 진행한다. creator 전용
 * 계좌/파트너 인증은 이 본인인증 이후 별도 API({@code BusinessAuthController})로 분리되어 있다.
 *
 * <p>{@code purpose}가 {@link AuthPurpose#EMAIL_FIND}면 회원 유형과 무관하게 로그인 없이
 * identityVerificationId로 CI를 조회해 이메일을 찾는 절차로 대신 처리된다.
 * 비워두면 {@link AuthPurpose#IDENTITY}(기존 동작)로 취급한다.</p>
 */
@Schema(description = "본인인증 진행 요청")
public record AuthVerificationRequest(

        @Schema(description = "IDENTITY(본인인증, 기본값, 창작자/관리자만 가능) | EMAIL_FIND(이메일 찾기)")
        AuthPurpose purpose,

        @Schema(description = "본인인증 요청(POST /auth/request) 시 발급받은 UUID (일반 회원·이메일 찾기 공용)")
        String identityVerificationId
) {}

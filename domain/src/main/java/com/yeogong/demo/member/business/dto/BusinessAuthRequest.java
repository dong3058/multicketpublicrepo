package com.yeogong.demo.member.business.dto;

import com.yeogong.demo.payment.BankCode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * creator 계좌/파트너 인증 요청 — 신규 제출(POST)·수정(PATCH) 공용. 전 필드 필수(부분 채움 불가)를
 * Bean Validation(`@NotNull`/`@NotBlank`)으로 강제한다 — 컨트롤러의 `@Valid`가 검증을 트리거하므로
 * 서비스 레이어에서 별도로 null 체크를 하지 않는다.
 *
 * <p>예금주명(accountHolderName)은 요청 필드로 받지 않는다 — 본인인증에서 검증된 실명
 * ({@code Member.name})만 계좌 소유주로 허용하므로, {@code BusinessAuthService}가 항상
 * {@code Member.name}을 그대로 사용한다(타인 명의 계좌 등록 자체가 요청 구조상 불가능해진다).</p>
 */
@Schema(description = "creator 계좌/파트너 인증 요청 — 전체 필드가 필수다. 예금주명은 본인인증된 실명이 그대로 쓰인다")
public record BusinessAuthRequest(

        @NotNull(message = "정산 계좌 은행 코드는 필수입니다.")
        @Schema(description = "정산 계좌 은행 코드")
        BankCode bankCode,

        @NotBlank(message = "정산 계좌번호는 필수입니다.")
        @Schema(description = "정산 계좌번호 (숫자만)", example = "110123456789")
        String accountNumber,

        @NotBlank(message = "정산 파트너(상호)명은 필수입니다.")
        @Schema(description = "정산 파트너(상호)명 (최대 50바이트, UTF-8 기준 — 한글 1자는 3바이트)", example = "여공 컴퍼니")
        String partnerName
) {}

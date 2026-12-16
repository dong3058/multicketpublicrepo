package com.yeogong.demo.member.business.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * KG이니시스 계좌인증(acctchk) STEP1~2를 프론트엔드/앱이 자체적으로 끝낸 뒤, STEP2 결과를 우리
 * 서버로 넘겨 STEP3(결과조회)/STEP4를 대신 수행해달라고 요청하는 바디 — {@code POST
 * /api/business-auth/verification/confirm} 전용.
 */
@Schema(description = "계좌 인증(acctchk) STEP2 결과를 서버로 전달해 STEP3/4 결과조회를 요청 — 성공해야 " +
        "실제로 저장/파트너 등록이 반영된다")
public record AccountVerificationConfirmRequest(

        @NotBlank(message = "mTxid는 필수입니다.")
        @Schema(description = "POST/PATCH /api/business-auth 응답으로 받았던 mTxid — STEP1 요청 시 그대로 쓴 값")
        String mTxid,

        @NotBlank(message = "authReqUrl은 필수입니다.")
        @Schema(description = "STEP2 결과 응답의 authReqUrl(결과조회 요청 URL)")
        String authReqUrl,

        @NotBlank(message = "txid는 필수입니다.")
        @Schema(description = "STEP2 결과 응답의 txid(계좌인증 트랜잭션 ID)")
        String txid
) {
}

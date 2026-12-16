package com.yeogong.demo.member.business.dto;

import com.yeogong.demo.member.dto.BusinessAuthSummary;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 계좌 인증 제출/수정(POST·PATCH /api/business-auth) 응답 — 두 가지 경우가 있다.
 *
 * <ol>
 *     <li>{@code verificationRequired=true}: KG이니시스 계좌인증(acctchk) STEP1~2를 프론트엔드/앱이
 *     자체적으로 진행해야 한다 — {@code mTxid}를 그 STEP1 요청의 가맹점 트랜잭션 ID로 그대로 사용하고,
 *     STEP2 결과(authReqUrl/txid)를 받으면 {@code POST /api/business-auth/verification/confirm}으로
 *     같은 {@code mTxid}와 함께 넘겨야 실제로 저장/파트너 등록이 반영된다. {@code summary}는 아직
 *     없다(null).</li>
 *     <li>{@code verificationRequired=false}: 계좌번호·은행코드가 기존과 동일해 재인증 없이 즉시
 *     반영됐다(예: 파트너명만 바꾼 경우) — {@code summary}에 최신 상태가 들어있고 {@code mTxid}는
 *     null이다.</li>
 * </ol>
 */
@Schema(description = "계좌 인증 제출/수정 응답 — verificationRequired에 따라 mTxid 또는 summary 중 하나만 " +
        "채워진다")
public record BusinessAuthSubmitResult(

        @Schema(description = "KG이니시스 계좌인증(acctchk) STEP1~2를 프론트엔드/앱이 새로 진행해야 하는지 여부")
        boolean verificationRequired,

        @Schema(description = "verificationRequired=true일 때만 채워진다 — STEP1 요청의 mTxid로 그대로 " +
                "쓰고, STEP2 결과를 이 값과 함께 /api/business-auth/verification/confirm으로 넘겨야 한다")
        String mTxid,

        @Schema(description = "verificationRequired=false일 때만 채워진다 — 재인증 없이 즉시 반영된 최신 상태")
        BusinessAuthSummary summary
) {
    public static BusinessAuthSubmitResult verificationRequired(String mTxid) {
        return new BusinessAuthSubmitResult(true, mTxid, null);
    }

    public static BusinessAuthSubmitResult completed(BusinessAuthSummary summary) {
        return new BusinessAuthSubmitResult(false, null, summary);
    }
}

package com.yeogong.demo.member.business.port;

/**
 * 계좌 1원 인증(예금주 확인) 결과 조회.
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code IniAcctChkClient}이다.</p>
 */
public interface AccountHolderCheckClient {

    Step4Result queryResult(String authReqUrl, String txid);

    boolean isSuccess(Step4Result result);

    /// {@link #queryResult}의 반환값 — 성공 여부는 {@link #isSuccess}로 판단한다.
    public record Step4Result(String resultCode, String resultMsg, String txid) {
    }
}

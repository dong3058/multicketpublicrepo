package com.yeogong.demo.payment.service;

import com.yeogong.demo.member.business.port.AccountHolderCheckClient;
import com.yeogong.demo.payment.exception.IniAcctChkApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;

/**
 * KG이니시스 계좌인증서비스(acctchk) 저수준 HTTP 클라이언트 — SDK 없이 {@link RestTemplate}로 직접
 * 호출한다. (https://manual.inicis.com/sa/acctchk.html)
 *
 * <p>매뉴얼의 4단계 프로세스 중 이 클래스(그리고 이 백엔드 전체)가 담당하는 범위는
 * <b>STEP3(결과조회 요청)/STEP4(결과조회 응답)뿐이다</b> — STEP1(계좌인증 요청 팝업 호출)과
 * STEP2(팝업 인증 진행·결과 수신)는 프론트엔드/앱이 이 백엔드를 거치지 않고 자체적으로 처리한다.
 * 프론트엔드는 STEP2에서 이니시스로부터 받은 {@code authReqUrl}/{@code txid}를 우리 서버의 인증
 * 엔드포인트({@code BusinessAuthService#confirmVerification}, {@code BusinessAuthController})로
 * 넘겨주기만 하면 되고, 그 시점부터가 이 클래스의 역할이다({@link #queryResult}).</p>
 */
@Slf4j
public class IniAcctChkClient implements AccountHolderCheckClient {

    private static final String RESULT_CODE_SUCCESS = "0000";

    private final RestTemplate restTemplate;
    private final String baseUrl;
    private final String mid;

    public IniAcctChkClient(RestTemplate restTemplate, String baseUrl, String mid) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
        this.mid = mid;
    }

    /**
     * STEP3(결과조회 요청) + STEP4(결과조회 응답)를 한 번에 수행한다 — 반드시 STEP2에서 받은
     * {@code authReqUrl}을 그대로 호출해야 하며(이니시스가 매 인증 건마다 발급), 호출 전에 그 URL이
     * 실제로 이니시스가 제공한 도메인인지 검증한다(매뉴얼이 "필수 검증"이라고 두 번 강조 — SSRF 방지).
     */
    @Override
    public Step4Result queryResult(String authReqUrl, String txid) {
        validateAuthReqUrl(authReqUrl);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.valueOf("application/json;charset=utf-8"));

        try {
            Step4Response response = restTemplate.postForObject(
                    authReqUrl, new HttpEntity<>(new Step3Request(mid, txid), headers), Step4Response.class);
            if (response == null) {
                throw new IniAcctChkApiException("이니시스 계좌인증 결과조회 응답이 비어 있습니다. txid=" + txid);
            }
            return new Step4Result(response.resultCode(), response.resultMsg(), response.txid());
        } catch (RestClientException e) {
            log.error("[IniAcctChkClient] 결과조회(STEP3) HTTP 호출 실패 — txid={}, reason={}", txid, e.getMessage());
            throw new IniAcctChkApiException("이니시스 계좌인증 결과조회 통신 중 오류가 발생했습니다. txid=" + txid, e);
        }
    }

    @Override

    public boolean isSuccess(Step4Result result) {
        return RESULT_CODE_SUCCESS.equals(result.resultCode());
    }

    /** authReqUrl이 이니시스가 실제로 제공하는 도메인(baseUrl과 동일 host)인지 확인한다 — SSRF 방지. */
    private void validateAuthReqUrl(String authReqUrl) {
        URI uri;
        URI expected;
        try {
            uri = URI.create(authReqUrl);
            expected = URI.create(baseUrl);
        } catch (IllegalArgumentException e) {
            throw new IniAcctChkApiException("authReqUrl 형식이 올바르지 않습니다: " + authReqUrl, e);
        }
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        boolean sameHost = expected.getHost() != null && expected.getHost().equalsIgnoreCase(uri.getHost());
        if (!https || !sameHost) {
            throw new IniAcctChkApiException(
                    "이니시스가 제공하지 않은 authReqUrl로 보여 결과조회를 중단합니다: " + authReqUrl);
        }
    }

    /// STEP3 결과조회 요청 바디.
    record Step3Request(String MID, String txid) {
    }

    /// STEP4 결과조회 응답 — SEED 암호화 필드(userName/acctNm/acctNo)는 클래스 javadoc의 사유로 매핑하지
    /// 않는다(플랫폼 파트너 등록은 이미 확보된 값을 그대로 쓰고, resultCode만으로 검증이 끝난다).
    record Step4Response(String resultCode, String resultMsg, String txid, String svcCd, String bankCd) {
    }

}

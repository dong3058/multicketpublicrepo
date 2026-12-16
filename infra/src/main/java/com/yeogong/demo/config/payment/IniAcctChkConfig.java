package com.yeogong.demo.config.payment;

import com.yeogong.demo.payment.service.IniAcctChkClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

/**
 * KG이니시스 계좌인증서비스(acctchk) API 연동 설정. (https://manual.inicis.com/sa/acctchk.html)
 *
 * <p>이 백엔드는 STEP3(결과조회 요청)/STEP4(결과조회 응답)만 담당한다 — STEP1(계좌인증 요청 팝업)과
 * STEP2(팝업 인증 진행·결과 수신)는 프론트엔드/앱이 자체적으로 처리하고, STEP2에서 받은
 * {@code authReqUrl}/{@code txid}만 우리 서버에 넘겨준다({@link IniAcctChkClient} javadoc 참고).
 * 그래서 STEP1의 authHash/userHash 계산에 필요한 apiKey는 이 설정에 없다 — STEP3 요청 바디는
 * {@code MID}와 {@code txid}만 필요하다.</p>
 */
@Configuration
public class IniAcctChkConfig {

    /**
     * 계좌인증서비스 도메인. 운영 {@code https://acctchk.inicis.com}, 스테이징
     * {@code https://stgacctchk.inicis.com}(매뉴얼의 방화벽 안내에 명시된 값).
     */
    // 필요 환경변수: INICIS_ACCTCHK_BASE_URL (미설정 시 운영 도메인 사용)
    @Value("${iniAcctChk.baseUrl}")
    private String baseUrl;

    /** MID(상점아이디) — STEP3 결과조회 요청 바디에 그대로 쓰인다. */
    // 필요 환경변수: INICIS_ACCTCHK_MID
    @Value("${iniAcctChk.mid}")
    private String mid;

    @Bean
    public IniAcctChkClient iniAcctChkClient() {
        return new IniAcctChkClient(new RestTemplate(), baseUrl, mid);
    }
}

package com.yeogong.demo.config.payment;

import com.yeogong.demo.payment.service.IniAmlPartnerClient;
import com.yeogong.demo.payment.service.IniPayReqClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

/**
 * KG이니시스 AML(가맹점/파트너 "정보등록" + "지급요청") API 연동 설정.
 * (https://manual.inicis.com/iniweb/opmall_aml.html — "정보등록"(#popup_110, POST
 * {@code /rest/api/openmall/upsert}) / "지급요청"(#req, POST {@code /rest/api/openmall/payreq}) 두 탭)
 *
 * <p>SDK 없이 순수 HTTP({@link RestTemplate})로 호출한다. {@link IniAmlPartnerClient}(정보등록)가 요청
 * 인코딩(Base64)·해시(userHash) 생성을 포함한 실제 호출을 담당하고,
 * {@link com.yeogong.demo.payment.service.PlatformPartnerClientService}가 도메인 매핑(Member/BankCode
 * → 이니시스 필드)을 거쳐 이 클라이언트를 호출한다. {@link IniPayReqClient}(지급요청)는
 * {@link com.yeogong.demo.payment.service.PlatformTransferClientService}가 같은 방식으로 호출한다 —
 * 두 API 모두 같은 가맹점(MID)·API KEY를 공유하므로({@code idMerchant}/{@code X-API-KEY}) baseUrl/mid/
 * apiKey를 그대로 재사용한다.</p>
 *
 * <p>정산 수기이체(PlatformTransferClientService)는 원래 PortOne을 그대로 썼으나, PortOne
 * "정산자동화 서비스" 신청이 막혀 있어 이 지급요청 API로 완전히 교체했다(task.md 1번/3번,
 * {@code docs/SETTLEMENT_FLOW.md} 참고). 티켓 결제(PaymentClient)는 이 교체 대상이 아니라 여전히
 * PortOne을 그대로 사용한다.</p>
 */
@Configuration
public class IniAmlConfig {

    /**
     * 이니시스 AML API 도메인. 매뉴얼에 명시된 운영 도메인은 {@code https://apiwi.inicis.com}이다.
     * 스테이징(테스트) 도메인은 매뉴얼에 공개되어 있지 않다 — "스테이징 테스트 희망 시 계약담당자
     * 문의"로만 안내되어 있으므로, 이니시스 기술지원으로부터 받는 대로 환경변수로 오버라이드한다.
     */
    // 필요 환경변수: INICIS_AML_BASE_URL (미설정 시 운영 도메인 https://apiwi.inicis.com 사용)
    @Value("${iniAml.baseUrl}")
    private String baseUrl;

    /** MID(상점아이디, idMerchant) — 이니시스 가맹점관리자에서 발급받는 값. */
    // 필요 환경변수: INICIS_AML_MID
    @Value("${iniAml.mid}")
    private String mid;

    /**
     * X-API-KEY — 가맹점관리자 &gt; 상점정보 &gt; 계약정보 &gt; KEY정보에서 발급받는다. 요청 헤더뿐
     * 아니라 userHash 생성(현재날짜+idMerchant+계좌번호평문+X-API-KEY)에도 그대로 쓰인다.
     */
    // 필요 환경변수: INICIS_AML_API_KEY
    @Value("${iniAml.apiKey}")
    private String apiKey;

    @Bean
    public IniAmlPartnerClient iniAmlPartnerClient() {
        return new IniAmlPartnerClient(new RestTemplate(), baseUrl, mid, apiKey);
    }

    @Bean
    public IniPayReqClient iniPayReqClient() {
        return new IniPayReqClient(new RestTemplate(), baseUrl, mid, apiKey);
    }
}

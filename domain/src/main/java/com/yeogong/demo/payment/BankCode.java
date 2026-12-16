package com.yeogong.demo.payment;

import lombok.Getter;

/**
 * PortOne 플랫폼 계좌/파트너 API가 쓰는 은행 코드.
 * (https://developers.portone.io/api/rest-v2/platform.account 의 bank enum 값과 1:1 대응)
 *
 * <p>infra 모듈의 {@code PortOneBankMapper}가 PortOne SDK의 {@code Bank} sealed 인스턴스로 변환한다 — 티켓 결제
 * (PaymentClient) 쪽 PortOne 연동에서 쓰인다. 정산 수기이체({@code PlatformTransferClientService})는
 * 더 이상 PortOne을 쓰지 않으므로(이니시스 "지급요청"으로 교체, task.md 1번/3번) 이 변환을 거치지
 * 않는다 — 이니시스 지급요청 API 자체가 은행 코드 파라미터를 받지 않는다(파트너 등록 시점에 이미
 * 계좌·은행 정보가 등록돼 있어 지급요청은 idMall로만 대상을 특정한다).</p>
 *
 * <p>{@link #toIniAmlBankCode()}로 KG이니시스 AML "정보등록"(POST /rest/api/openmall/upsert)의
 * {@code cdBank} 3자리 코드로도 변환한다 — {@code PlatformPartnerClientService}(파트너 등록, 이니시스로
 * 교체됨)가 사용한다. 매핑 출처는 https://manual.inicis.com/iniweb/opmall_aml.html 하단 은행코드 표.
 * 이 enum은 원래 PortOne 기준(외국계 은행·보증기금 등 포함)으로 만들어져 있어, 이니시스 표에 없는
 * 코드는 매핑하지 않고 예외를 던진다.</p>
 *
 * <p>계좌인증서비스(acctchk, https://manual.inicis.com/sa/acctchk.html)의 {@code bankCd} 파라미터도
 * 같은 이니시스 표준 은행코드 표를 쓰지만(002=한국산업은행, 088=신한은행 등), 그 STEP1 요청은 이
 * 백엔드가 아니라 프론트엔드/앱이 직접 구성하므로 이 메서드가 그쪽에서 쓰이지는 않는다 —
 * {@code IniAcctChkClient}는 STEP3/4(결과조회)만 담당한다.</p>
 */
@Getter
public enum BankCode {

    BANK_OF_KOREA("한국은행"),
    KDB("산업은행"),
    IBK("기업은행"),
    KOOKMIN("국민은행"),
    SUHYUP("수협은행"),
    KEXIM("수출입은행"),
    NONGHYUP("NH농협은행"),
    LOCAL_NONGHYUP("지역농축협"),
    WOORI("우리은행"),
    STANDARD_CHARTERED("SC제일은행"),
    CITI("한국씨티은행"),
    SUHYUP_FEDERATION("수협중앙회"),
    DAEGU("아이엠뱅크"),
    BUSAN("부산은행"),
    KWANGJU("광주은행"),
    JEJU("제주은행"),
    JEONBUK("전북은행"),
    KYONGNAM("경남은행"),
    KFCC("새마을금고"),
    SHINHYUP("신협"),
    SAVINGS_BANK("저축은행"),
    MORGAN_STANLEY("모간스탠리은행"),
    HSBC("HSBC은행"),
    DEUTSCHE("도이치은행"),
    JPMC("제이피모간체이스은행"),
    MIZUHO("미즈호은행"),
    MUFG("엠유에프지은행"),
    BANK_OF_AMERICA("BOA은행"),
    BNP_PARIBAS("비엔피파리바은행"),
    ICBC("중국공상은행"),
    BANK_OF_CHINA("중국은행"),
    NFCF("산림조합중앙회"),
    UOB("대화은행"),
    BOCOM("교통은행"),
    CCB("중국건설은행"),
    POST("우체국"),
    KODIT("신용보증기금"),
    KIBO("기술보증기금"),
    HANA("하나은행"),
    SHINHAN("신한은행"),
    K_BANK("케이뱅크"),
    KAKAO("카카오뱅크"),
    TOSS("토스뱅크"),
    MISC_FOREIGN("기타 외국계은행(중국 농업은행 등)"),
    SGI("서울보증보험"),
    KCIS("한국신용정보원"),
    YUANTA_SECURITIES("유안타증권"),
    KB_SECURITIES("KB증권"),
    SANGSANGIN_SECURITIES("상상인증권"),
    HANYANG_SECURITIES("한양증권"),
    LEADING_SECURITIES("리딩투자증권"),
    BNK_SECURITIES("BNK투자증권"),
    IBK_SECURITIES("IBK투자증권"),
    DAOL_SECURITIES("다올투자증권"),
    MIRAE_ASSET_SECURITIES("미래에셋증권"),
    SAMSUNG_SECURITIES("삼성증권"),
    KOREA_SECURITIES("한국투자증권"),
    NH_SECURITIES("NH투자증권"),
    KYOBO_SECURITIES("교보증권"),
    HI_SECURITIES("하이투자증권"),
    HYUNDAI_MOTOR_SECURITIES("현대차증권"),
    KIWOOM_SECURITIES("키움증권"),
    EBEST_SECURITIES("LS증권"),
    SK_SECURITIES("SK증권"),
    DAISHIN_SECURITIES("대신증권"),
    HANHWA_SECURITIES("한화투자증권"),
    HANA_SECURITIES("하나증권"),
    TOSS_SECURITIES("토스증권"),
    SHINHAN_SECURITIES("신한투자증권"),
    DB_SECURITIES("DB금융투자"),
    EUGENE_SECURITIES("유진투자증권"),
    MERITZ_SECURITIES("메리츠증권"),
    KAKAO_PAY_SECURITIES("카카오페이증권"),
    BOOKOOK_SECURITIES("부국증권"),
    SHINYOUNG_SECURITIES("신영증권"),
    CAPE_SECURITIES("케이프투자증권"),
    KOREA_SECURITIES_FINANCE("한국증권금융"),
    KOREA_FOSS_SECURITIES("한국포스증권"),
    WOORI_INVESTMENT_BANK("우리종합금융");

    private final String label;

    BankCode(String label) {
        this.label = label;
    }

    /**
     * KG이니시스 AML "정보등록"의 {@code cdBank} 값(3자리 문자열)으로 변환한다.
     * 매핑되지 않는 코드(이니시스 표에 없는 외국계 은행·보증기금·일부 증권사 등)는
     * {@link UnsupportedOperationException}을 던진다 — 잘못된 코드로 등록을 시도하는 대신 호출부에서
     * 명확히 실패하게 한다.
     *
     * <p>{@code SAVINGS_BANK}("저축은행", 일반 명칭)는 이니시스 표의 "050 바로저축은행"(특정 저축은행
     * 브랜드)에 잠정 매핑했다 — 정확히 같은 대상인지 불확실하므로 사용 전 이니시스 기술지원에 확인이
     * 필요하다(TODO).</p>
     */
    public String toIniAmlBankCode() {
        return switch (this) {
            case KDB -> "002";
            case IBK -> "003";
            case KOOKMIN -> "004";
            case SUHYUP -> "007";
            case NONGHYUP -> "011";
            case WOORI -> "020";
            case STANDARD_CHARTERED -> "023";
            case CITI -> "027";
            case DAEGU -> "031";
            case BUSAN -> "032";
            case KWANGJU -> "034";
            case JEJU -> "035";
            case JEONBUK -> "037";
            case KYONGNAM -> "039";
            case KFCC -> "045";
            case SHINHYUP -> "048";
            case SAVINGS_BANK -> "050"; // TODO: "바로저축은행" 한정인지 확인 필요 — 위 javadoc 참고
            case NFCF -> "064";
            case POST -> "071";
            case HANA -> "081";
            case SHINHAN -> "088";
            case K_BANK -> "089";
            case KAKAO -> "090";
            case TOSS -> "092";
            case YUANTA_SECURITIES -> "209";
            case KB_SECURITIES -> "218";
            case DAOL_SECURITIES -> "227";
            case MIRAE_ASSET_SECURITIES -> "238";
            case SAMSUNG_SECURITIES -> "240";
            case KOREA_SECURITIES -> "243";
            case NH_SECURITIES -> "247";
            case KYOBO_SECURITIES -> "261";
            case HYUNDAI_MOTOR_SECURITIES -> "263";
            case KIWOOM_SECURITIES -> "264";
            case EBEST_SECURITIES -> "265";
            case SK_SECURITIES -> "266";
            case DAISHIN_SECURITIES -> "267";
            case HANHWA_SECURITIES -> "269";
            case HANA_SECURITIES -> "270";
            case TOSS_SECURITIES -> "271";
            case SHINHAN_SECURITIES -> "278";
            case DB_SECURITIES -> "279";
            case EUGENE_SECURITIES -> "280";
            case MERITZ_SECURITIES -> "287";
            default -> throw new UnsupportedOperationException(
                    "이니시스 AML 정보등록이 지원하지 않는 은행코드입니다: " + this.name() + "(" + label + ")");
        };
    }
}

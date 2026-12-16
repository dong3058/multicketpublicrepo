package com.yeogong.demo.payment.service;

import com.yeogong.demo.payment.BankCode;
import io.portone.sdk.server.common.Bank;

/**
 * 도메인 {@link BankCode}를 PortOne SDK의 {@link Bank} sealed 인스턴스로 바꾼다.
 * (https://developers.portone.io/api/rest-v2/platform.account 의 bank enum 값과 1:1 대응)
 *
 * <p>원래 {@code BankCode#toPortOneBank()}였는데, 도메인이 PortOne SDK를 직접 의존하지 않도록 infra로 옮겼다.</p>
 */
public final class PortOneBankMapper {

    private PortOneBankMapper() {
    }

    public static Bank toPortOneBank(BankCode bankCode) {
        return switch (bankCode) {
            case BANK_OF_KOREA -> Bank.BankOfKorea.INSTANCE;
            case KDB -> Bank.Kdb.INSTANCE;
            case IBK -> Bank.Ibk.INSTANCE;
            case KOOKMIN -> Bank.Kookmin.INSTANCE;
            case SUHYUP -> Bank.Suhyup.INSTANCE;
            case KEXIM -> Bank.Kexim.INSTANCE;
            case NONGHYUP -> Bank.Nonghyup.INSTANCE;
            case LOCAL_NONGHYUP -> Bank.LocalNonghyup.INSTANCE;
            case WOORI -> Bank.Woori.INSTANCE;
            case STANDARD_CHARTERED -> Bank.StandardChartered.INSTANCE;
            case CITI -> Bank.Citi.INSTANCE;
            case SUHYUP_FEDERATION -> Bank.SuhyupFederation.INSTANCE;
            case DAEGU -> Bank.Daegu.INSTANCE;
            case BUSAN -> Bank.Busan.INSTANCE;
            case KWANGJU -> Bank.Kwangju.INSTANCE;
            case JEJU -> Bank.Jeju.INSTANCE;
            case JEONBUK -> Bank.Jeonbuk.INSTANCE;
            case KYONGNAM -> Bank.Kyongnam.INSTANCE;
            case KFCC -> Bank.Kfcc.INSTANCE;
            case SHINHYUP -> Bank.Shinhyup.INSTANCE;
            case SAVINGS_BANK -> Bank.SavingsBank.INSTANCE;
            case MORGAN_STANLEY -> Bank.MorganStanley.INSTANCE;
            case HSBC -> Bank.Hsbc.INSTANCE;
            case DEUTSCHE -> Bank.Deutsche.INSTANCE;
            case JPMC -> Bank.Jpmc.INSTANCE;
            case MIZUHO -> Bank.Mizuho.INSTANCE;
            case MUFG -> Bank.Mufg.INSTANCE;
            case BANK_OF_AMERICA -> Bank.BankOfAmerica.INSTANCE;
            case BNP_PARIBAS -> Bank.BnpParibas.INSTANCE;
            case ICBC -> Bank.Icbc.INSTANCE;
            case BANK_OF_CHINA -> Bank.BankOfChina.INSTANCE;
            case NFCF -> Bank.Nfcf.INSTANCE;
            case UOB -> Bank.Uob.INSTANCE;
            case BOCOM -> Bank.Bocom.INSTANCE;
            case CCB -> Bank.Ccb.INSTANCE;
            case POST -> Bank.Post.INSTANCE;
            case KODIT -> Bank.Kodit.INSTANCE;
            case KIBO -> Bank.Kibo.INSTANCE;
            case HANA -> Bank.Hana.INSTANCE;
            case SHINHAN -> Bank.Shinhan.INSTANCE;
            case K_BANK -> Bank.KBank.INSTANCE;
            case KAKAO -> Bank.Kakao.INSTANCE;
            case TOSS -> Bank.Toss.INSTANCE;
            case MISC_FOREIGN -> Bank.MiscForeign.INSTANCE;
            case SGI -> Bank.Sgi.INSTANCE;
            case KCIS -> Bank.Kcis.INSTANCE;
            case YUANTA_SECURITIES -> Bank.YuantaSecurities.INSTANCE;
            case KB_SECURITIES -> Bank.KbSecurities.INSTANCE;
            case SANGSANGIN_SECURITIES -> Bank.SangsanginSecurities.INSTANCE;
            case HANYANG_SECURITIES -> Bank.HanyangSecurities.INSTANCE;
            case LEADING_SECURITIES -> Bank.LeadingSecurities.INSTANCE;
            case BNK_SECURITIES -> Bank.BnkSecurities.INSTANCE;
            case IBK_SECURITIES -> Bank.IbkSecurities.INSTANCE;
            case DAOL_SECURITIES -> Bank.DaolSecurities.INSTANCE;
            case MIRAE_ASSET_SECURITIES -> Bank.MiraeAssetSecurities.INSTANCE;
            case SAMSUNG_SECURITIES -> Bank.SamsungSecurities.INSTANCE;
            case KOREA_SECURITIES -> Bank.KoreaSecurities.INSTANCE;
            case NH_SECURITIES -> Bank.NhSecurities.INSTANCE;
            case KYOBO_SECURITIES -> Bank.KyoboSecurities.INSTANCE;
            case HI_SECURITIES -> Bank.HiSecurities.INSTANCE;
            case HYUNDAI_MOTOR_SECURITIES -> Bank.HyundaiMotorSecurities.INSTANCE;
            case KIWOOM_SECURITIES -> Bank.KiwoomSecurities.INSTANCE;
            case EBEST_SECURITIES -> Bank.EbestSecurities.INSTANCE;
            case SK_SECURITIES -> Bank.SkSecurities.INSTANCE;
            case DAISHIN_SECURITIES -> Bank.DaishinSecurities.INSTANCE;
            case HANHWA_SECURITIES -> Bank.HanhwaSecurities.INSTANCE;
            case HANA_SECURITIES -> Bank.HanaSecurities.INSTANCE;
            case TOSS_SECURITIES -> Bank.TossSecurities.INSTANCE;
            case SHINHAN_SECURITIES -> Bank.ShinhanSecurities.INSTANCE;
            case DB_SECURITIES -> Bank.DbSecurities.INSTANCE;
            case EUGENE_SECURITIES -> Bank.EugeneSecurities.INSTANCE;
            case MERITZ_SECURITIES -> Bank.MeritzSecurities.INSTANCE;
            case KAKAO_PAY_SECURITIES -> Bank.KakaoPaySecurities.INSTANCE;
            case BOOKOOK_SECURITIES -> Bank.BookookSecurities.INSTANCE;
            case SHINYOUNG_SECURITIES -> Bank.ShinyoungSecurities.INSTANCE;
            case CAPE_SECURITIES -> Bank.CapeSecurities.INSTANCE;
            case KOREA_SECURITIES_FINANCE -> Bank.KoreaSecuritiesFinance.INSTANCE;
            case KOREA_FOSS_SECURITIES -> Bank.KoreaFossSecurities.INSTANCE;
            case WOORI_INVESTMENT_BANK -> Bank.WooriInvestmentBank.INSTANCE;
        };
    }
}

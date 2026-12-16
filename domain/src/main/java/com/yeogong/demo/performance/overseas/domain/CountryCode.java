package com.yeogong.demo.performance.overseas.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.List;

public enum CountryCode {
    US("United States Of America", "미국"),
    AD("Andorra", "안도라"),
    AI("Anguilla", "앵귈라"),
    AR("Argentina", "아르헨티나"),
    AU("Australia", "호주"),
    AT("Austria", "오스트리아"),
    AZ("Azerbaijan", "아제르바이잔"),
    BS("Bahamas", "바하마"),
    BH("Bahrain", "바레인"),
    BB("Barbados", "바베이도스"),
    BE("Belgium", "벨기에"),
    BM("Bermuda", "버뮤다"),
    BR("Brazil", "브라질"),
    BG("Bulgaria", "불가리아"),
    CA("Canada", "캐나다"),
    CL("Chile", "칠레"),
    CN("China", "중국"),
    CO("Colombia", "콜롬비아"),
    CR("Costa Rica", "코스타리카"),
    HR("Croatia", "크로아티아"),
    CY("Cyprus", "키프로스"),
    CZ("Czech Republic", "체코"),
    DK("Denmark", "덴마크"),
    DO("Dominican Republic", "도미니카공화국"),
    EC("Ecuador", "에콰도르"),
    EE("Estonia", "에스토니아"),
    FO("Faroe Islands", "페로제도"),
    FI("Finland", "핀란드"),
    FR("France", "프랑스"),
    GE("Georgia", "조지아"),
    DE("Germany", "독일"),
    GH("Ghana", "가나"),
    GI("Gibraltar", "지브롤터"),
    GB("Great Britain", "영국"),
    GR("Greece", "그리스"),
    HK("Hong Kong", "홍콩"),
    HU("Hungary", "헝가리"),
    IS("Iceland", "아이슬란드"),
    IN("India", "인도"),
    IE("Ireland", "아일랜드"),
    IL("Israel", "이스라엘"),
    IT("Italy", "이탈리아"),
    JM("Jamaica", "자메이카"),
    JP("Japan", "일본"),
    KR("Korea, Republic of", "대한민국"),
    LV("Latvia", "라트비아"),
    LB("Lebanon", "레바논"),
    LT("Lithuania", "리투아니아"),
    LU("Luxembourg", "룩셈부르크"),
    MY("Malaysia", "말레이시아"),
    MT("Malta", "몰타"),
    MX("Mexico", "멕시코"),
    MC("Monaco", "모나코"),
    ME("Montenegro", "몬테네그로"),
    MA("Morocco", "모로코"),
    NL("Netherlands", "네덜란드"),
    AN("Netherlands Antilles", "네덜란드령 안틸레스"),
    NZ("New Zealand", "뉴질랜드"),
    ND("Northern Ireland", "북아일랜드"),
    NO("Norway", "노르웨이"),
    PE("Peru", "페루"),
    PL("Poland", "폴란드"),
    PT("Portugal", "포르투갈"),
    RO("Romania", "루마니아"),
    RU("Russian Federation", "러시아"),
    LC("Saint Lucia", "세인트루시아"),
    SA("Saudi Arabia", "사우디아라비아"),
    RS("Serbia", "세르비아"),
    SG("Singapore", "싱가포르"),
    SK("Slovakia", "슬로바키아"),
    SI("Slovenia", "슬로베니아"),
    ZA("South Africa", "남아프리카공화국"),
    ES("Spain", "스페인"),
    SE("Sweden", "스웨덴"),
    CH("Switzerland", "스위스"),
    TW("Taiwan", "대만"),
    TH("Thailand", "태국"),
    TT("Trinidad and Tobago", "트리니다드토바고"),
    TR("Turkey", "튀르키예"),
    UA("Ukraine", "우크라이나"),
    AE("United Arab Emirates", "아랍에미리트"),
    UY("Uruguay", "우루과이"),
    VE("Venezuela", "베네수엘라"),
    /** 유럽 국가 그룹을 나타내는 가상 코드 — DB에 저장되지 않음 */
    EU("Europe", "유럽"),
    /** US, GB, EU 이외 모든 국가를 나타내는 가상 코드 — DB에 저장되지 않음 */
    ETC("etc", "기타");

    public static final List<CountryCode> EU_COUNTRIES = List.of(DE, IE, DK, BE, PL, CZ, AT);

    private final String countryName;
    private final String koreanName;

    CountryCode(String countryName, String koreanName) {
        this.countryName = countryName;
        this.koreanName = koreanName;
    }

    public String getCountryName() {
        return countryName;
    }

    public String getKoreanName() {
        return koreanName;
    }

    public boolean isEu() {
        return this == EU;
    }

    public boolean isEtc() {
        return this == ETC;
    }

    public static CountryCode fromCode(String code) {
        if (code == null || code.isBlank()) return null;
        try {
            return valueOf(code.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static CountryCode fromCountryName(String name) {
        if (name == null || name.isBlank()) return null;
        for (CountryCode c : values()) {
            if (c.countryName.equalsIgnoreCase(name)) return c;
        }
        return null;
    }

    @JsonCreator
    public static CountryCode fromJson(String value) {
        if (value == null || value.isBlank()) return null;
        CountryCode byCode = fromCode(value);
        return byCode != null ? byCode : fromCountryName(value);
    }
}

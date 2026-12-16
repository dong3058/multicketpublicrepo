package com.yeogong.demo.performance.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Getter;

import java.util.Arrays;
@Getter
public enum Genre {

    //kopies api-->name
    // shcate=true: KOPIS 공통코드 문서의 "장르 코드(shcate)" 표에 실제로 존재하는 코드.
    // KID/OPEN은 "장르 구분 코드(catecode, 예매상황판용)" 표 전용이라 shcate 쿼리 파라미터로는 못 쓴다.

    AAAA("연극", true),
    GGGA("뮤지컬", true),
    CCCA("서양음악(클래식)", true),
    CCCC ("한국음악(국악)", true),
    CCCD ("대중음악", true),
    BBBC ("무용(서양/한국무용)", true),
    BBBE ("대중무용", true),
    EEEB("서커스/마술", true),
    EEEA ("복합", true),
    KID ("아동", false),
    OPEN ("오픈런", false),
    ETC("기타", false);

    @JsonValue
    private String value;
    private boolean shcateCode;

    Genre(String value, boolean shcateCode) {
        this.value = value;
        this.shcateCode = shcateCode;
    }


    @JsonCreator
    public static Genre getGenreEnum(String val){
        if(val==null){
            return Genre.ETC;
        }
        return Arrays.stream(Genre.values()).filter(x->{
            return x.getValue().equals(val);
        }).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown genre code: " + val));
    }

    /**
     * shcate 쿼리 파라미터 값(예: "AAAA")을 KOPIS 공통코드 문서 기준으로 검증한다.
     * {@link #getGenreEnum(String)}은 genrenm(한글명) 매칭용이라 shcate 코드 검증에는 쓸 수 없다.
     */
    public static Genre fromShcate(String shcate) {
        return Arrays.stream(Genre.values())
                .filter(Genre::isShcateCode)
                .filter(x -> x.name().equals(shcate))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown shcate code: " + shcate));
    }
}

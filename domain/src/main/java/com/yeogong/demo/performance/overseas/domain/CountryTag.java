package com.yeogong.demo.performance.overseas.domain;

import com.fasterxml.jackson.annotation.JsonCreator;

public enum CountryTag {
    US, GB, EU, ETC;

    /** 개별 CountryCode → 필터 태그로 변환 */
    public static CountryTag from(CountryCode code) {
        if (code == null) return null;
        if (code == CountryCode.US) return US;
        if (code == CountryCode.GB) return GB;
        if (CountryCode.EU_COUNTRIES.contains(code)) return EU;
        return ETC;
    }

    @JsonCreator
    public static CountryTag fromJson(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

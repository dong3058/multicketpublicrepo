package com.yeogong.demo.userlog.metadata.overseas;

import com.fasterxml.jackson.annotation.JsonTypeName;
import com.yeogong.demo.userlog.MetaData;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@JsonTypeName("country_tab_click")
public class CountryTabClickMetaData implements MetaData {

    private String countryCode;

    private CountryTabClickMetaData(String countryCode) {
        this.countryCode = countryCode;
    }

    public static CountryTabClickMetaData of(String countryCode) {
        return new CountryTabClickMetaData(countryCode);
    }
}

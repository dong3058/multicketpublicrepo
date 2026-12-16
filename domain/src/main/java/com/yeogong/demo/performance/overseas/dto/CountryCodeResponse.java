package com.yeogong.demo.performance.overseas.dto;

import com.yeogong.demo.performance.overseas.domain.CountryCode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
@Schema(description = "국가 코드 항목")
public class CountryCodeResponse {

    @Schema(description = "국가 코드", example = "US")
    private final String code;

    @Schema(description = "국가 표시명", example = "United States Of America")
    private final String name;

    private CountryCodeResponse(String code, String name) {
        this.code = code;
        this.name = name;
    }

    public static CountryCodeResponse from(CountryCode countryCode) {
        return new CountryCodeResponse(countryCode.name(), countryCode.getCountryName());
    }
}

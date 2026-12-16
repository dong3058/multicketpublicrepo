package com.yeogong.demo.holiday.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlElementWrapper;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlRootElement;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 공공데이터포털 특일 정보 API(SpcdeInfoService/getRestDeInfo) 응답 — 요청한 연/월에 해당하는
 * 공휴일 목록만 담는다. 해당 월에 공휴일이 하나도 없으면 {@code items}가 빈 엘리먼트로 내려오는데,
 * 이 경우 {@link Items#item}은 빈 리스트로 남는다.
 */
@JacksonXmlRootElement(localName = "response")
@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class HolidayApiResponse {

    private Header header;
    private Body body;

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Header {
        private String resultCode;
        private String resultMsg;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Body {
        private Items items;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Items {
        @JacksonXmlElementWrapper(useWrapping = false)
        @JacksonXmlProperty(localName = "item")
        private List<HolidayItem> item = new ArrayList<>();
    }

    public List<HolidayItem> getItemsOrEmpty() {
        if (body == null || body.getItems() == null || body.getItems().getItem() == null) {
            return List.of();
        }
        return body.getItems().getItem();
    }
}

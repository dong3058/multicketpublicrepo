package com.yeogong.demo.performance.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlElementWrapper;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class KopisDetailItem {

    @JacksonXmlProperty(localName = "prfcast")
    private String castInfo;

    @JacksonXmlProperty(localName = "prfcrew")
    private String crewInfo;

    @JacksonXmlProperty(localName = "prfruntime")
    private String runTime;

    @JacksonXmlProperty(localName = "prfage")
    private String ageLimit;

    @JacksonXmlProperty(localName = "pcseguidance")
    private String priceInfo;

    @JacksonXmlProperty(localName = "sty")
    private String synopsis;

    @JacksonXmlProperty(localName = "daehakro")
    private String daehakro;

    @JacksonXmlProperty(localName = "area")
    private String area;

    @JacksonXmlProperty(localName = "child")
    private String child;

    @JacksonXmlProperty(localName = "festival")
    private String festival;

    @JacksonXmlProperty(localName = "dtguidance")
    private String scheduleInfo;

    @JacksonXmlElementWrapper(localName = "styurls")
    @JacksonXmlProperty(localName = "styurl")
    private List<String> styUrls = new ArrayList<>();

    @JacksonXmlElementWrapper(localName = "relates")
    @JacksonXmlProperty(localName = "relate")
    private List<KopisRelateItem> relates = new ArrayList<>();
}

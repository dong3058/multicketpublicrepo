package com.yeogong.demo.performance.dto;

import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class KopisRelateItem {

    @JacksonXmlProperty(localName = "relatenm")
    private String name;

    @JacksonXmlProperty(localName = "relateurl")
    private String url;
}

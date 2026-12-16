package com.yeogong.demo.performance.dto;

import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlRootElement;
import lombok.Getter;
import lombok.NoArgsConstructor;

@JacksonXmlRootElement(localName = "dbs")
@Getter
@NoArgsConstructor
public class KopisDetailResponse {

    @JacksonXmlProperty(localName = "db")
    private KopisDetailItem item;
}

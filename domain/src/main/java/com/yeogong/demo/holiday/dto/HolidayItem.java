package com.yeogong.demo.holiday.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class HolidayItem {

    private static final DateTimeFormatter LOCDATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    @JacksonXmlProperty(localName = "locdate")
    private String locdate;

    @JacksonXmlProperty(localName = "dateName")
    private String dateName;

    @JacksonXmlProperty(localName = "isHoliday")
    private String isHoliday;

    public boolean isHoliday() {
        return "Y".equalsIgnoreCase(isHoliday);
    }

    public LocalDate toLocalDate() {
        return LocalDate.parse(locdate, LOCDATE_FORMATTER);
    }
}

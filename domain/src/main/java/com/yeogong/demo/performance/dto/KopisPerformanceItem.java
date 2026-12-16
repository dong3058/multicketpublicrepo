package com.yeogong.demo.performance.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;
import com.yeogong.demo.performance.Performance;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class KopisPerformanceItem {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy.MM.dd");

    @JacksonXmlProperty(localName = "mt20id")
    private String id;

    @JacksonXmlProperty(localName = "prfnm")
    private String title;

    @JacksonXmlProperty(localName = "prfpdfrom")
    private String startDate;

    @JacksonXmlProperty(localName = "prfpdto")
    private String endDate;

    @JacksonXmlProperty(localName = "fcltynm")
    private String venueName;

    @JacksonXmlProperty(localName = "poster")
    private String posterUrl;

    @JacksonXmlProperty(localName = "area")
    private String area;

    @JacksonXmlProperty(localName = "genrenm")
    private String genre;

    @JacksonXmlProperty(localName = "openrun")
    private String openRun;

    public Performance toEntity(LocalDateTime syncedAt) {
        LocalDateTime parsedStartDate = parseDate(startDate);
        return Performance.builder()
                .kopisId(id)
                .title(title)
                .venue_name(venueName)
                .start_date(parsedStartDate)
                .end_date(parseDate(endDate))
                // KOPIS는 "예매 가능 일자"를 별도로 내려주지 않으므로 공연 시작일과 동일하게 취급한다.
                // ticket_open_date는 DB 제약상 NOT NULL이라, start_date 자체를 못 받은 경우(드묾)에는
                // now()로 대체한다(마이그레이션의 레거시 데이터 백필과 동일한 방어 규칙).
                .ticketOpenDate(parsedStartDate != null ? parsedStartDate : LocalDateTime.now())
                .area(area)
                .isOpenRun("Y".equalsIgnoreCase(openRun))
                .posterUrl(posterUrl)
                .syncedAt(syncedAt)
                .build();
    }

    private LocalDateTime parseDate(String date) {
        if (date == null || date.isBlank()) return null;
        return LocalDate.parse(date, DATE_FORMATTER).atStartOfDay();
    }
}

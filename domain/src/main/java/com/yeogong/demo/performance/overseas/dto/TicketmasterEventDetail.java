package com.yeogong.demo.performance.overseas.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class TicketmasterEventDetail {

    private String pleaseNote;
    private List<PriceRange> priceRanges = Collections.emptyList();
    private Dates dates;
    private Sales sales;

    @JsonProperty("_embedded")
    private Embedded embedded;

    public Double getPriceMin() {
        if (priceRanges == null || priceRanges.isEmpty()) return null;
        return priceRanges.get(0).getMin();
    }

    public Double getPriceMax() {
        if (priceRanges == null || priceRanges.isEmpty()) return null;
        return priceRanges.get(0).getMax();
    }

    public String getPriceCurrency() {
        if (priceRanges == null || priceRanges.isEmpty()) return null;
        return priceRanges.get(0).getCurrency();
    }

    public String getCity() {
        Venue venue = firstVenue();
        return venue != null && venue.getCity() != null ? venue.getCity().getName() : null;
    }

    public String getVenueName() {
        Venue venue = firstVenue();
        return venue != null ? venue.getName() : null;
    }

    // 목록 응답(TicketmasterEvent)과 같이 첫 attraction/venue를 묶음 키에 쓴다.
    public String getFirstVenueId() {
        Venue venue = firstVenue();
        return venue != null ? venue.getId() : null;
    }

    public String getFirstAttractionId() {
        if (embedded == null || embedded.getAttractions() == null || embedded.getAttractions().isEmpty()) return null;
        Attraction attraction = embedded.getAttractions().get(0);
        return attraction != null ? attraction.getId() : null;
    }

    public String getCountryCode() {
        Venue venue = firstVenue();
        return venue != null && venue.getCountry() != null ? venue.getCountry().getCountryCode() : null;
    }

    public String getAddress() {
        Venue venue = firstVenue();
        return venue != null && venue.getAddress() != null ? venue.getAddress().getLine1() : null;
    }

    public String getTimezone() {
        return dates != null ? dates.getTimezone() : null;
    }

    public Boolean getSpanMultipleDays() {
        return dates != null ? dates.getSpanMultipleDays() : null;
    }

    // localDate/localTime과 달리 공연장 현지 시각이 아니라 UTC 기준 ISO-8601 instant 문자열
    // (예: "2024-06-02T00:30:00Z")이다. dateTBA/noSpecificTime 등으로 시각이 불명확한 이벤트는
    // Ticketmaster가 이 필드를 아예 안 내려줄 수 있다.
    public String getStartDateTime() {
        if (dates == null || dates.getStart() == null) return null;
        return dates.getStart().getDateTime();
    }

    public String getEndDateTime() {
        if (dates == null || dates.getEnd() == null) return null;
        return dates.getEnd().getDateTime();
    }

    // dates.start/end(공연 자체 날짜)와 달리 예매 가능 기간이라, 대부분 단일 날짜 이벤트에도
    // 채워져 있다. UTC 기준 ISO-8601 instant 문자열(예: "2024-01-01T10:00:00Z")로 내려온다.
    public String getSalesStartDateTime() {
        if (sales == null || sales.getPublicSale() == null) return null;
        return sales.getPublicSale().getStartDateTime();
    }

    public String getSalesEndDateTime() {
        if (sales == null || sales.getPublicSale() == null) return null;
        return sales.getPublicSale().getEndDateTime();
    }

    private Venue firstVenue() {
        if (embedded == null || embedded.getVenues() == null || embedded.getVenues().isEmpty()) return null;
        return embedded.getVenues().get(0);
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PriceRange {
        private String type;
        private String currency;
        private Double min;
        private Double max;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Embedded {
        private List<Venue> venues = Collections.emptyList();
        private List<Attraction> attractions = Collections.emptyList();
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Attraction {
        private String id;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Venue {
        private String id;
        private String name;
        private City city;
        private Country country;
        private Address address;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class City {
        private String name;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Country {
        private String name;
        private String countryCode;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Address {
        private String line1;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Dates {
        private Start start;
        private End end;
        private String timezone;
        private Boolean spanMultipleDays;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Start {
        private String localDate;
        private String localTime;
        private String dateTime;
        private Boolean dateTBD;
        private Boolean dateTBA;
        private Boolean timeTBA;
        private Boolean noSpecificTime;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class End {
        private String localDate;
        private String localTime;
        private String dateTime;
        private Boolean approximate;
        private Boolean noSpecificTime;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Sales {
        // "public"은 자바 예약어라 필드명을 그대로 못 써서 @JsonProperty로 매핑한다.
        @JsonProperty("public")
        private PublicSale publicSale;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PublicSale {
        private String startDateTime;
        private String endDateTime;
        private Boolean startTBD;
        private Boolean startTBA;
    }
}

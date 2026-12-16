package com.yeogong.demo.performance.overseas.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.yeogong.demo.performance.overseas.domain.OverseaGroupKey;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class TicketmasterEvent {

    private String id;
    private String name;
    private String url;
    private List<Image> images = Collections.emptyList();
    private List<Classification> classifications = Collections.emptyList();

    @JsonProperty("_embedded")
    private Embedded embedded;

    // 여러 attraction(공동 출연 등)이나 venue가 붙은 이벤트도 첫 번째 것을 대표로 묶음 키에 쓴다.
    public String getFirstAttractionId() {
        return embedded == null ? null : firstId(embedded.getAttractions());
    }

    public String getFirstVenueId() {
        return embedded == null ? null : firstId(embedded.getVenues());
    }

    public String getGroupKey() {
        return OverseaGroupKey.of(getFirstAttractionId(), getFirstVenueId(), name, id);
    }

    private static String firstId(List<IdName> items) {
        if (items == null || items.isEmpty() || items.get(0) == null) return null;
        return items.get(0).getId();
    }

    public String getFirstImageUrl() {
        if (images == null || images.isEmpty()) return null;
        return images.get(0).getUrl();
    }

    public String getPrimarySegmentId() {
        return classifications == null ? null : classifications.stream()
                .filter(Classification::isPrimary)
                .findFirst()
                .map(c -> c.getSegment() != null ? c.getSegment().getId() : null)
                .orElse(null);
    }

    public String getPrimaryGenreId() {
        return classifications == null ? null : classifications.stream()
                .filter(Classification::isPrimary)
                .findFirst()
                .map(c -> c.getGenre() != null ? c.getGenre().getId() : null)
                .orElse(null);
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Embedded {
        private List<IdName> attractions = Collections.emptyList();
        private List<IdName> venues = Collections.emptyList();
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Image {
        private String url;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Classification {
        private boolean primary;
        private IdName segment;
        private IdName genre;
    }

    @Getter
    @NoArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class IdName {
        private String id;
        private String name;
    }
}

package com.yeogong.demo.performance.overseas.dto;

import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * task.md 5-1 — 해외 공연 상세 화면 없이 목록 카드에서 바로 티켓마스터로 나가야 해서,
 * 상세에만 있던 url/venueName/startDate/countryTag를 목록 DTO에도 실어주는지 검증한다.
 * 카드는 공연 묶음 단위라 묶음 엔티티의 값을 그대로 옮긴다.
 */
@DisplayName("OverseaPerformanceListDto.from")
class OverseaPerformanceListDtoTest {

    @Test
    @DisplayName("url/venueName/startDate/countryTag가 묶음 값 그대로 채워진다")
    void mapsNewCardFields() {
        LocalDate startDate = LocalDate.of(2025, 6, 1);
        LocalDateTime salesStartDate = LocalDateTime.of(2025, 1, 1, 10, 0);
        LocalDateTime salesEndDate = LocalDateTime.of(2025, 6, 1, 18, 0);
        OverseaPerformanceGroup group = OverseaPerformanceGroup.builder()
                .groupKey("A:K1|V:V1")
                .ticketmasterId("TM-1")
                .name("Radiohead Live")
                .genreId("KnvZfZ7v7l1")
                .url("https://ticketmaster.com/event/1")
                .imageUrl("https://img.example.com/1.jpg")
                .venueName("Wembley Stadium")
                .city("London")
                .country(CountryCode.GB)
                .countryTag(CountryTag.GB)
                .startDate(startDate)
                .endDate(LocalDate.of(2025, 6, 30))
                .salesStartDate(salesStartDate)
                .salesEndDate(salesEndDate)
                .eventCount(3)
                .build();

        OverseaPerformanceListDto dto = OverseaPerformanceListDto.from(group);

        assertThat(dto.getTicketmasterId()).isEqualTo("TM-1");
        assertThat(dto.getUrl()).isEqualTo("https://ticketmaster.com/event/1");
        assertThat(dto.getVenueName()).isEqualTo("Wembley Stadium");
        assertThat(dto.getStartDate()).isEqualTo(startDate);
        assertThat(dto.getEndDate()).isEqualTo(LocalDate.of(2025, 6, 30));
        assertThat(dto.getCountry()).isEqualTo("Great Britain");
        assertThat(dto.getCountryTag()).isEqualTo(CountryTag.GB);
        assertThat(dto.getSalesStartDate()).isEqualTo(salesStartDate);
        assertThat(dto.getSalesEndDate()).isEqualTo(salesEndDate);
    }

    @Test
    @DisplayName("상세 동기화가 아직 안 된 묶음이면 카드 부가 필드는 모두 null이다")
    void beforeDetailSync_newFieldsAreNull() {
        OverseaPerformanceGroup group = OverseaPerformanceGroup.builder()
                .groupKey("E:TM-2")
                .ticketmasterId("TM-2")
                .name("Not Synced Yet")
                .imageUrl("https://img.example.com/2.jpg")
                .eventCount(1)
                .build();

        OverseaPerformanceListDto dto = OverseaPerformanceListDto.from(group);

        assertThat(dto.getUrl()).isNull();
        assertThat(dto.getVenueName()).isNull();
        assertThat(dto.getStartDate()).isNull();
        assertThat(dto.getCountry()).isNull();
        assertThat(dto.getCountryTag()).isNull();
        assertThat(dto.getSalesStartDate()).isNull();
        assertThat(dto.getSalesEndDate()).isNull();
    }
}

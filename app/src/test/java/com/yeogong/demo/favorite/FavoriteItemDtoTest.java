package com.yeogong.demo.favorite;

import com.yeogong.demo.favorite.dto.FavoriteItemDto;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * task.md 5-2 — 관심목록 카드에 필요한 필드(회차 시간/무료 여부/공연장명/국가 태그/링크)가
 * 국내·해외 각각 올바르게 채워지는지 검증한다.
 */
@DisplayName("FavoriteItemDto.from")
class FavoriteItemDtoTest {

    @Test
    @DisplayName("국내 공연 — price=0이면 isFree=true이고, 전달받은 nextSessionDate를 그대로 담는다")
    void fromPerformance_freeAndNextSessionDate() {
        Performance performance = Performance.builder()
                .kopisId("KOPIS-1")
                .title("테스트 공연")
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .price(0L)
                .build();
        LocalDateTime nextSession = LocalDateTime.of(2025, 6, 4, 20, 0);

        FavoriteItemDto dto = FavoriteItemDto.from(1L, performance, nextSession);

        assertThat(dto.getPerformanceType()).isEqualTo(PerformanceType.PERFORMANCE);
        assertThat(dto.getVenueName()).isEqualTo("테스트 공연장");
        assertThat(dto.isFree()).isTrue();
        assertThat(dto.getNextSessionDate()).isEqualTo(nextSession);
        assertThat(dto.getGenres()).isEmpty();
        assertThat(dto.getCountryTag()).isNull();
        assertThat(dto.getUrl()).isNull();
    }

    @Test
    @DisplayName("국내 공연 — price가 0보다 크면 isFree=false다")
    void fromPerformance_paidIsNotFree() {
        Performance performance = Performance.builder()
                .kopisId("KOPIS-2")
                .title("유료 공연")
                .venue_name("공연장")
                .area("서울특별시")
                .price(30_000L)
                .build();

        FavoriteItemDto dto = FavoriteItemDto.from(1L, performance, null);

        assertThat(dto.isFree()).isFalse();
    }

    @Test
    @DisplayName("국내 공연 — price가 null이면 무료로 취급한다")
    void fromPerformance_nullPriceIsFree() {
        Performance performance = Performance.builder()
                .kopisId("KOPIS-3")
                .title("가격 미정 공연")
                .venue_name("공연장")
                .area("서울특별시")
                .build();

        FavoriteItemDto dto = FavoriteItemDto.from(1L, performance, null);

        assertThat(dto.isFree()).isTrue();
    }

    @Test
    @DisplayName("해외 공연 — venueName/countryTag/url이 묶음 값 그대로 채워지고, 국내 전용 필드는 비어있다")
    void fromOverseaPerformance_mapsOverseaOnlyFields() {
        OverseaPerformanceGroup group = OverseaPerformanceGroup.builder()
                .groupKey("A:K1|V:V1")
                .ticketmasterId("TM-1")
                .name("Radiohead Live")
                .genreId("KnvZfZ7v7l1")
                .url("https://ticketmaster.com/event/1")
                .imageUrl("https://img.example.com/1.jpg")
                .venueName("Madison Square Garden")
                .city("New York")
                .country(CountryCode.US)
                .countryTag(CountryTag.US)
                .startDate(LocalDate.of(2025, 6, 1))
                .endDate(LocalDate.of(2025, 6, 30))
                .eventCount(2)
                .build();

        FavoriteItemDto dto = FavoriteItemDto.from(2L, group);

        assertThat(dto.getPerformanceType()).isEqualTo(PerformanceType.OVERSEA);
        assertThat(dto.getVenueName()).isEqualTo("Madison Square Garden");
        assertThat(dto.getCountryTag()).isEqualTo(CountryTag.US);
        assertThat(dto.getUrl()).isEqualTo("https://ticketmaster.com/event/1");
        assertThat(dto.getGenres()).isEmpty();
        assertThat(dto.isFree()).isFalse();
        assertThat(dto.getNextSessionDate()).isNull();
    }
}

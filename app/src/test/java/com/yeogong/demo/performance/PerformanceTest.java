package com.yeogong.demo.performance;

import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.dto.KopisPerformanceItem;
import com.yeogong.demo.performance.dto.Region;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PerformanceTest {

    @Test
    @DisplayName("생성 시 area에 대응하는 region이 함께 설정된다")
    void builder_setsRegionFromArea() {
        Performance performance = Performance.builder()
                .title("레미제라블")
                .venue_name("블루스퀘어")
                .area("부산광역시")
                .isOpenRun(false)
                .build();

        assertThat(performance.getArea()).isEqualTo(Area.BUSAN);
        assertThat(performance.getRegion()).isEqualTo(Region.BUSAN);
    }

    @Test
    @DisplayName("updateRegistered로 area 변경 시 region도 함께 갱신된다")
    void updateRegistered_updatesRegionFromArea() {
        Performance performance = Performance.builder()
                .title("레미제라블")
                .venue_name("블루스퀘어")
                .area("서울특별시")
                .isOpenRun(false)
                .build();

        performance.updateRegistered("레미제라블", "블루스퀘어", LocalDateTime.now(), LocalDateTime.now(),
                List.of(), Area.JEJU, false,
                "120분", 0, "시놉시스", null, 10000L);

        assertThat(performance.getArea()).isEqualTo(Area.JEJU);
        assertThat(performance.getRegion()).isEqualTo(Region.JEJU);
    }

    @Test
    @DisplayName("KOPIS 동기화로 area 변경 시 region도 함께 갱신된다")
    void updatePerformanceIfExist_updatesRegionWhenAreaProvided() {
        Performance performance = Performance.builder()
                .title("레미제라블")
                .venue_name("블루스퀘어")
                .area("서울특별시")
                .isOpenRun(false)
                .build();

        KopisPerformanceItem item = new KopisPerformanceItem();
        ReflectionTestUtils.setField(item, "area", "대전광역시");

        performance.updatePerformanceIfExist(item, LocalDateTime.now());

        assertThat(performance.getArea()).isEqualTo(Area.DAEJEON);
        assertThat(performance.getRegion()).isEqualTo(Region.DAEJEON);
    }

    @Test
    @DisplayName("KOPIS 동기화는 기존 공연의 공연명을 덮어쓰지 않고 나머지 필드만 갱신한다")
    void updatePerformanceIfExist_keepsTitleButUpdatesOtherFields() {
        Performance performance = Performance.builder()
                .title("관리자가 바꾼 공연명")
                .venue_name("블루스퀘어")
                .area("서울특별시")
                .isOpenRun(false)
                .posterUrl("old-poster")
                .build();
        LocalDateTime syncedAt = LocalDateTime.of(2026, 12, 5, 0, 0);

        KopisPerformanceItem item = new KopisPerformanceItem();
        ReflectionTestUtils.setField(item, "title", "KOPIS 원래 공연명");
        ReflectionTestUtils.setField(item, "venueName", "샤롯데씨어터");
        ReflectionTestUtils.setField(item, "posterUrl", "new-poster");

        performance.updatePerformanceIfExist(item, syncedAt);

        assertThat(performance.getTitle()).isEqualTo("관리자가 바꾼 공연명");
        assertThat(performance.getVenue_name()).isEqualTo("샤롯데씨어터");
        assertThat(performance.getPosterUrl()).isEqualTo("new-poster");
        assertThat(performance.getSyncedAt()).isEqualTo(syncedAt);
    }

    @Test
    @DisplayName("KOPIS 동기화 응답에 공연명만 있어도 기존 공연명은 그대로다")
    void updatePerformanceIfExist_titleOnlyItem_keepsTitle() {
        Performance performance = Performance.builder()
                .title("원래 공연명")
                .venue_name("블루스퀘어")
                .area("서울특별시")
                .isOpenRun(false)
                .build();

        KopisPerformanceItem item = new KopisPerformanceItem();
        ReflectionTestUtils.setField(item, "title", "다른 공연명");

        performance.updatePerformanceIfExist(item, LocalDateTime.now());

        assertThat(performance.getTitle()).isEqualTo("원래 공연명");
    }

    @Test
    @DisplayName("detailImageUrls 없이 생성하면 빈 목록으로 초기화된다 (KOPIS 연동 케이스)")
    void builder_withoutDetailImageUrls_initializesEmptyList() {
        Performance performance = Performance.builder()
                .title("레미제라블")
                .venue_name("블루스퀘어")
                .area("서울특별시")
                .isOpenRun(false)
                .build();

        assertThat(performance.getDetailImageUrls()).isEmpty();
    }

    @Test
    @DisplayName("updateDetailImageUrls로 상세페이지 이미지를 갱신할 수 있다")
    void updateDetailImageUrls_replacesList() {
        Performance performance = Performance.builder()
                .title("레미제라블")
                .venue_name("블루스퀘어")
                .area("서울특별시")
                .isOpenRun(false)
                .build();

        performance.updateDetailImageUrls(List.of("url1", "url2"));

        assertThat(performance.getDetailImageUrls()).containsExactly("url1", "url2");
    }

    @Test
    @DisplayName("상세페이지 이미지는 6장 이상 등록할 수 없다")
    void updateDetailImageUrls_rejectsMoreThanFive() {
        Performance performance = Performance.builder()
                .title("레미제라블")
                .venue_name("블루스퀘어")
                .area("서울특별시")
                .isOpenRun(false)
                .build();

        assertThatThrownBy(() -> performance.updateDetailImageUrls(List.of("url1", "url2", "url3", "url4", "url5", "url6")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("최대 5장");
    }
}

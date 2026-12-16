package com.yeogong.demo.banner;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Banner.update() — imageUrl/linkUrl/노출기간은 전량 교체, title/content는 null이면 기존 값을
 * 유지한다(사용자 추가 지시). 빈 문자열("")은 "값 있음"으로 취급해 실제로 지워진다.
 */
class BannerTest {

    private Banner buildBanner() {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime end = LocalDateTime.now().plusDays(30);
        return new Banner(null, "https://cdn.test/old.jpg", "https://old-link", start, end,
                "기존 제목", "기존 내용");
    }

    @Test
    @DisplayName("title/content가 null이면 기존 값을 유지한다")
    void update_nullTitleAndContent_keepsExisting() {
        Banner banner = buildBanner();
        LocalDateTime newStart = LocalDateTime.now().plusDays(2);
        LocalDateTime newEnd = LocalDateTime.now().plusDays(40);

        banner.update("https://cdn.test/new.jpg", "https://new-link", newStart, newEnd, null, null);

        assertThat(banner.getTitle()).isEqualTo("기존 제목");
        assertThat(banner.getContent()).isEqualTo("기존 내용");
        // 나머지 필드는 그대로 전량 교체된다.
        assertThat(banner.getImageUrl()).isEqualTo("https://cdn.test/new.jpg");
        assertThat(banner.getLinkUrl()).isEqualTo("https://new-link");
        assertThat(banner.getExposureStartDate()).isEqualTo(newStart);
        assertThat(banner.getExposureEndDate()).isEqualTo(newEnd);
    }

    @Test
    @DisplayName("title/content에 값을 보내면 그 값으로 교체된다")
    void update_nonNullTitleAndContent_replacesExisting() {
        Banner banner = buildBanner();

        banner.update(banner.getImageUrl(), banner.getLinkUrl(), banner.getExposureStartDate(),
                banner.getExposureEndDate(), "새 제목", "새 내용");

        assertThat(banner.getTitle()).isEqualTo("새 제목");
        assertThat(banner.getContent()).isEqualTo("새 내용");
    }

    @Test
    @DisplayName("title/content에 빈 문자열을 보내면 실제로 빈 문자열로 지워진다(null과 다르게 취급)")
    void update_emptyStringTitleAndContent_clearsExisting() {
        Banner banner = buildBanner();

        banner.update(banner.getImageUrl(), banner.getLinkUrl(), banner.getExposureStartDate(),
                banner.getExposureEndDate(), "", "");

        assertThat(banner.getTitle()).isEmpty();
        assertThat(banner.getContent()).isEmpty();
    }
}

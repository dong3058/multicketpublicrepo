package com.yeogong.demo.performance.festival.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 카드로 옮겨 오는 공연의 새 공연명(retitle) 규칙. 카드 이름·회차는 재계산 스냅샷이 채우는 값이라 직접 넣는다. */
class FestivalGroupTest {

    @Test
    @DisplayName("카드 이름이 묶음 키의 축제명과 같으면 공연명의 축제명·회차를 카드 것으로 바꾼다")
    void retitle_whenNameMatchesKey() {
        FestivalGroup group = group("b연극제_2099", 2099, "B연극제", 16);

        assertThat(group.retitle("제3회 A연극제 햄릿")).isEqualTo("제16회 B연극제 햄릿");
    }

    @Test
    @DisplayName("카드 이름에 띄어쓰기가 있어도 정규화한 키가 같으면 바꾸고, 회차가 없으면 회차를 떼어낸다")
    void retitle_spacedNameWithoutRound() {
        FestivalGroup group = group("서울미래연극제_2026", 2026, "서울 미래 연극제", null);

        assertThat(group.retitle("제3회 A연극제, 햄릿")).isEqualTo("서울 미래 연극제, 햄릿");
    }

    @Test
    @DisplayName("혼자 묶인 P:공연id 카드, 키와 이름이 다른 카드, 이름이 없는 카드로 옮기면 공연명을 그대로 둔다")
    void retitle_keepsTitleWhenNameDiffersFromKey() {
        String title = "제3회 A연극제 햄릿";

        assertThat(group("P:123", 2099, "B연극제", 1).retitle(title)).isEqualTo(title);
        assertThat(group("엠티테스트수동묶음_2099", 2099, "B연극제", 1).retitle(title)).isEqualTo(title);
        assertThat(group("b연극제_2099", 2099, null, null).retitle(title)).isEqualTo(title);
        assertThat(group("b연극제_2099", 2099, "키워드없는이름", null).retitle(title)).isEqualTo(title);
    }

    @Test
    @DisplayName("바꾼 공연명이 255자면 허용하고 256자면 IllegalArgumentException으로 막는다")
    void retitle_rejectsOverMaxLength() {
        FestivalGroup group = group("b연극제_2099", 2099, "B연극제", 16);
        // "제16회 B연극제 " 10자 + 작품명
        String fits = "제3회 A연극제 " + "가".repeat(245);
        String overflows = "제3회 A연극제 " + "가".repeat(246);

        assertThat(group.retitle(fits)).hasSize(255);
        assertThatThrownBy(() -> group.retitle(overflows))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static FestivalGroup group(String groupKey, int year, String name, Integer roundNo) {
        FestivalGroup group = FestivalGroup.create(groupKey, year);
        ReflectionTestUtils.setField(group, "name", name);
        ReflectionTestUtils.setField(group, "roundNo", roundNo);
        return group;
    }
}

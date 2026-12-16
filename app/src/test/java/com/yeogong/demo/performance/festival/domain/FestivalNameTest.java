package com.yeogong.demo.performance.festival.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** 공연명 → 축제명·회차 추출 규칙. 예시는 dev DB의 실제 KOPIS 축제 공연명이다. */
class FestivalNameTest {

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource(delimiter = '|', value = {
            "제26회 월드 2인극 페스티벌, 길|월드2인극페스티벌",
            "제26회 월드 2인극페스티벌, 맨홀|월드2인극페스티벌",
            "서울 어텀 페스타, 덜미쇼: 그건 문제가 아니야|서울어텀페스타",
            "서울어텀페스타, 저승난장|서울어텀페스타",
            "제6회 소극장 공유 페스티벌 연극, 생각을 잇-다: 송별회|소극장공유페스티벌",
            "리: 바운드 축제, 꽃신 그 길을 따라|리:바운드축제",
            "빛고을 어린이 연극잔치, 거꾸로 청개구리|빛고을어린이연극잔치",
            "하슬라국제예술제, 사랑에서 열정으로|하슬라국제예술제",
            "Ob/scene Festival (옵/신) , 산맥: 산맥|ob/scenefestival",
            "[패키지] 서리풀 재즈페스타|서리풀재즈페스타",
            "제9회 진주 국제 재즈페스티벌 (12.02)|진주국제재즈페스티벌",
    })
    @DisplayName("가장 먼저 나오는 키워드까지를 축제명으로 쓰고, 공백 제거·소문자로 비교한다")
    void keywordExtraction(String title, String normalized) {
        assertThat(FestivalName.from(title)).get()
                .extracting(FestivalName::normalized)
                .isEqualTo(normalized);
    }

    @Test
    @DisplayName("같은 위치에서 겹치면 긴 키워드를 쓴다 — festival이 fest보다 먼저")
    void longerKeywordWinsAtSamePosition() {
        assertThat(FestivalName.from("WE ARE FESTIVAL vol.3")).get()
                .extracting(FestivalName::displayName)
                .isEqualTo("WE ARE FESTIVAL");
    }

    @Test
    @DisplayName("SPAF·ST-NOVA는 키워드보다 먼저 고유 축제명으로 잡는다 — 대소문자·하이픈·공백 무시")
    void uniqueNamesFirst() {
        assertThat(FestivalName.from("제1회 ST-NOVA: 우전 연극제 청년경연작, 스윌링 업")).get()
                .extracting(FestivalName::normalized).isEqualTo("stnova");
        assertThat(FestivalName.from("제1회 ST NOVA [일반 패키지]")).get()
                .extracting(FestivalName::normalized).isEqualTo("stnova");
        assertThat(FestivalName.from("SPAF, 문라이트 오키나와")).get()
                .extracting(FestivalName::displayName).isEqualTo("SPAF");
    }

    @Test
    @DisplayName("앞쪽 제N회는 회차로 떼어낸다")
    void roundIsSeparated() {
        FestivalName name = FestivalName.from("제16회 서울미래연극제, 자소서_찐최종_복구됨").orElseThrow();

        assertThat(name.displayName()).isEqualTo("서울미래연극제");
        assertThat(name.roundNo()).isEqualTo(16);
        assertThat(FestivalName.from("서울어텀페스타, 파편").orElseThrow().roundNo()).isNull();
    }

    @Test
    @DisplayName("키워드가 없으면 축제명을 뽑지 않는다(음악제·무용제는 키워드에서 뺐다)")
    void noKeyword() {
        assertThat(FestivalName.from("라라라온 [서울 클럽샤프]")).isEmpty();
        assertThat(FestivalName.from("제4회 DMZ OPEN 국제음악제, Pulse - 시작의 박동")).isEmpty();
        assertThat(FestivalName.from(null)).isEmpty();
    }

    @Test
    @DisplayName("카드 이름 — 회차가 있으면 회차, 없으면 연도")
    void label() {
        assertThat(FestivalName.label("서울미래연극제", 16, 2026)).isEqualTo("제16회 서울미래연극제");
        assertThat(FestivalName.label("젊은연극제", null, 2026)).isEqualTo("2026 젊은연극제");
    }

    @ParameterizedTest(name = "{0} → {3}")
    @CsvSource(delimiter = '|', nullValues = "NULL", value = {
            "제3회 A연극제 햄릿|B연극제|16|제16회 B연극제 햄릿",
            "제3회 엠티테스트연극제, 작품B|엠티테스트비연극제|NULL|엠티테스트비연극제, 작품B",
            "엠티테스트비연극제, 작품B|엠티테스트연극제|3|제3회 엠티테스트연극제, 작품B",
            "[패키지] 제3회 A연극제, 햄릿|B연극제|16|[패키지] 제16회 B연극제, 햄릿",
            "SPAF, 문라이트 오키나와|B연극제|1|제1회 B연극제, 문라이트 오키나와",
            "제1회 ST NOVA: 작품|B연극제|2|제2회 B연극제: 작품",
            "엠티테스트 단독공연|B연극제|16|제16회 B연극제 엠티테스트 단독공연",
            "제2회 단독공연|B연극제|NULL|B연극제 단독공연",
            "[ST-NOVA 패키지] 햄릿|B연극제|2|[ST-NOVA 패키지] 제2회 B연극제 햄릿",
    })
    @DisplayName("공연명 바꾸기 — 축제명(앞쪽 제N회 포함)만 바꾸고 [머리말]·작품명은 두며, 축제명이 없으면 앞에 붙인다")
    void replaceName(String title, String displayName, Integer roundNo, String expected) {
        assertThat(FestivalName.replaceName(title, displayName, roundNo)).isEqualTo(expected);
    }

    @Test
    @DisplayName("공연명이 없으면 바꾼 공연명은 회차+축제명뿐이다")
    void replaceName_nullTitle() {
        assertThat(FestivalName.replaceName(null, "B연극제", 1)).isEqualTo("제1회 B연극제");
        assertThat(FestivalName.replaceName("  ", "B연극제", null)).isEqualTo("B연극제");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "제3회 엠티테스트연극제, 작품B",
            "엠티테스트 단독공연",
            "[패키지] 서리풀 재즈페스타",
            "SPAF, 문라이트 오키나와",
            "WE ARE FESTIVAL vol.3",
    })
    @DisplayName("바꾼 공연명에서 다시 뽑은 축제명·회차는 바꿔 넣은 축제명·회차다 — 묶음 키가 옮긴 카드와 같아진다")
    void replaceName_roundTrip(String title) {
        FestivalName parsed = FestivalName.from(FestivalName.replaceName(title, "엠티테스트 비연극제", 5)).orElseThrow();

        assertThat(parsed.displayName()).isEqualTo("엠티테스트 비연극제");
        assertThat(parsed.normalized()).isEqualTo("엠티테스트비연극제");
        assertThat(parsed.roundNo()).isEqualTo(5);
    }
}

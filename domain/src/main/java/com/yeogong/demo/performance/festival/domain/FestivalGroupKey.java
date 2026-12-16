package com.yeogong.demo.performance.festival.domain;

import com.yeogong.demo.performance.festival.dto.FestivalPerformanceRow;

/**
 * 축제 묶음 키. 축제명이 있으면 "공백 제거·소문자 축제명_시작 연도"(예: 서울미래연극제_2026)라 같은 축제라도 해마다 카드가
 * 따로 생긴다. 12월~1월에 걸쳐 갈라진 축제는 관리자 합치기로 처리한다. 축제명을 못 뽑은 공연은 "P:공연id"로 혼자 묶여 개별
 * 공연으로 보인다.
 */
public final class FestivalGroupKey {

    private static final String SINGLE_PREFIX = "P:";

    private FestivalGroupKey() {
    }

    public static String of(FestivalPerformanceRow row) {
        return FestivalName.from(row.title())
                .map(name -> of(name, row.startYear()))
                .orElse(SINGLE_PREFIX + row.id());
    }

    public static String of(FestivalName name, int year) {
        return name.normalized() + "_" + year;
    }
}

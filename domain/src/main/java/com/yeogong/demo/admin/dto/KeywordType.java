package com.yeogong.demo.admin.dto;

public enum KeywordType {
    // ISDAEHAKRO(대학로 전용 타입)는 없앴다 — 대학로가 지역에서 장르(GenreType.DAEHAKRO)로 합쳐지며
    // GENRE 키워드의 "DAEHAKRO"와 같은 값을 두 번 내려주는 중복이 됐기 때문이다(095 changelog가 기존 행을 지운다).
    GENRE,FREE,OVERSEA;

    /** FREE 타입에서 허용되는 유일한 값. 대응하는 enum이 없어 상수로 직접 관리한다. */
    public static final String FREE_LABEL = "무료";
}
